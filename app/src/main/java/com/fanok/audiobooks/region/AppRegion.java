package com.fanok.audiobooks.region;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import com.fanok.audiobooks.net.AppProxy;

import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The region of the user's connection ({@link Region}): checked once per process {@link #START_DELAY_S} after the
 * app starts ({@link #start}, like the update check) and again when the network changes ({@link #networkChanged}),
 * on a thread of its own, by {@link RegionCheck}; the result is
 * kept in the settings ({@link #last}) and logged, and a found region sets the default routes of the sources
 * ({@link AppProxy#applyRegionDefaults}). The requests bypass the app's proxy ({@link DirectNet}); a system
 * VPN, which an app cannot bypass, gives the VPN's region, and the result says so.
 */
public final class AppRegion {

    /** The region of the last check ({@link #last}); the source screens watch it. */
    public static final String PREF_REGION = "region";
    static final String PREF_COUNTRY = "region_country";
    static final String PREF_SOURCE = "region_source";
    static final String PREF_VIA = "region_via";
    static final String PREF_VPN = "region_vpn";
    static final String PREF_AT = "region_at";
    private static final long START_DELAY_S = 5;
    private static final String TAG = "AppRegion";
    private static boolean started; // main thread
    /** The VPN state a re-check last ran for, one running now, and the latest state told; main thread. */
    private static Boolean checkedVpn;
    private static boolean rechecking;
    private static boolean vpnNow;
    /** Another default network came that no check has seen yet ({@link #networkMoved}); whether the latest is validated. */
    private static boolean moved;
    private static boolean validatedNow;

    private AppRegion() {
    }

    /** Schedules the check, once per process. */
    public static void start(@NonNull Context context) {
        if (started) {
            return;
        }
        started = true;
        rechecking = true; // what the network does meanwhile waits for this check
        Context app = context.getApplicationContext();
        ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "region");
            thread.setDaemon(true);
            return thread;
        });
        worker.schedule(() -> {
            try {
                runCheck(app, false);
            } finally {
                worker.shutdown();
            }
        }, START_DELAY_S, TimeUnit.SECONDS);
    }

    /**
     * Another default network came (Wi-Fi ↔ mobile, another Wi-Fi) or the default one went: Wi-Fi behind a router's
     * VPN or abroad and a mobile network or roaming leave the country differently, so the region is checked again once
     * the next network is validated ({@link #networkChanged}); a network never validated is not checked, where the
     * check would fall back to the SIM or the time zone. Main thread.
     */
    public static void networkMoved() {
        moved = true;
        validatedNow = false; // until the new network's own capabilities say so
    }

    /**
     * The state of the default network: a VPN or not ({@code vpn}), validated or not. When the VPN differs from what
     * the last check saw, or another network came ({@link #networkMoved}) and is validated, the region (and so the
     * routes the sources take by default) may differ too, and it is checked again once. Main thread.
     */
    public static void networkChanged(@NonNull Context context, boolean vpn, boolean validated) {
        vpnNow = vpn;
        validatedNow = validated;
        if (!started || rechecking) {
            return;
        }
        RegionCheck.Result last = last(context); // none: the start's check failed, a validated network checks again
        boolean vpnChanged = last != null && last.vpn != vpn && !Boolean.valueOf(vpn).equals(checkedVpn);
        if (!vpnChanged && !(moved && validated)) {
            return;
        }
        checkedVpn = vpn;
        if (validated) {
            moved = false; // a check on a network not validated yet leaves the move for later
        }
        rechecking = true;
        Context app = context.getApplicationContext();
        new Thread(() -> runCheck(app, true), "region").start();
    }

    /**
     * One check on this worker, then, on the main thread, what the network did meanwhile ({@link #networkChanged}).
     * When the start's check got the region from no network (offline then), it is made again once a network is
     * validated; a re-check that got none is not repeated before the next move.
     */
    private static void runCheck(@NonNull Context app, boolean recheck) {
        boolean told = false;
        try {
            told = check(app, recheck);
        } finally {
            boolean again = !told && !recheck;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                rechecking = false;
                moved |= again;
                networkChanged(app, vpnNow, validatedNow);
            });
        }
    }

    /** The result of the last check; null before the first one. */
    @Nullable
    public static RegionCheck.Result last(@NonNull Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        try {
            String region = prefs.getString(PREF_REGION, null);
            return region == null ? null : new RegionCheck.Result(Region.valueOf(region),
                    prefs.getString(PREF_COUNTRY, ""), RegionCheck.Source.valueOf(prefs.getString(PREF_SOURCE, "NONE")),
                    prefs.getString(PREF_VIA, ""), prefs.getBoolean(PREF_VPN, false));
        } catch (ClassCastException | IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * One check, on the worker; never throws. True when the network told the region (a service, the IP table). A
     * re-check that only guessed from the device (mobile network, SIM, time zone) keeps the last result and routes: on
     * a network that answers nothing, a guess could take a working route from a source.
     */
    private static boolean check(@NonNull Context app, boolean recheck) {
        long began = SystemClock.elapsedRealtime();
        List<String> failed = new ArrayList<>();
        DirectNet net = new DirectNet();
        RegionCheck.Result result;
        try {
            result = RegionCheck.run(device(app), net, () -> table(app), failed);
        } catch (RuntimeException e) {
            Log.w(TAG, "Region check failed", e);
            return false;
        } finally {
            net.close();
        }
        boolean told = result.source == RegionCheck.Source.SERVICE || result.source == RegionCheck.Source.IP_TABLE;
        if (recheck && !told) {
            Log.i(TAG, "Re-check told nothing (" + result + "), the last result stays");
            return false;
        }
        PreferenceManager.getDefaultSharedPreferences(app).edit()
                .putString(PREF_REGION, result.region.name())
                .putString(PREF_COUNTRY, result.country)
                .putString(PREF_SOURCE, result.source.name())
                .putString(PREF_VIA, result.via)
                .putBoolean(PREF_VPN, result.vpn)
                .putLong(PREF_AT, System.currentTimeMillis())
                .apply();
        Log.i(TAG, result + " in " + (SystemClock.elapsedRealtime() - began) + " ms"
                + (failed.isEmpty() ? "" : "; did not tell: " + failed));
        if (result.source != RegionCheck.Source.NONE) {
            try {
                // at every start: a region changed since re-routes the sources the user did not set by hand
                AppProxy.applyRegionDefaults(app);
            } catch (RuntimeException e) {
                Log.w(TAG, "Region routes not applied", e);
            }
        }
        return told;
    }

    /** The table, read in place: about 3 KB at open, then at most one block of 512 bytes a lookup. */
    @Nullable
    private static IpRegions table(@NonNull Context app) {
        AssetManager assets = app.getAssets();
        try (AssetFileDescriptor fd = assets.openFd(IpRegions.ASSET)) {
            return IpRegions.open((position, buffer, offset, length) -> read(assets, position, buffer, offset, length),
                    fd.getLength());
        } catch (IOException e) {
            Log.w(TAG, "No IP region table", e);
            return null;
        }
    }

    /** {@code length} bytes of the table from {@code position}: it lies uncompressed in the APK (app/build.gradle). */
    private static void read(AssetManager assets, long position, byte[] buffer, int offset, int length)
            throws IOException {
        try (AssetFileDescriptor fd = assets.openFd(IpRegions.ASSET); FileInputStream in = fd.createInputStream()) {
            FileChannel channel = in.getChannel();
            ByteBuffer to = ByteBuffer.wrap(buffer, offset, length);
            while (to.hasRemaining()) {
                if (channel.read(to, fd.getStartOffset() + position + to.position() - offset) < 0) {
                    throw new EOFException();
                }
            }
        }
    }

    /** What the device knows: the active network, the data SIM's mobile network and country, the time zone. */
    @NonNull
    private static RegionCheck.Device device(@NonNull Context app) {
        RegionCheck.Device device = new RegionCheck.Device();
        try {
            ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
            Network network = connectivity == null ? null : connectivity.getActiveNetwork();
            NetworkCapabilities caps = network == null ? null : connectivity.getNetworkCapabilities(network);
            device.online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            device.vpn = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            LinkProperties link = network == null ? null : connectivity.getLinkProperties(network);
            if (link != null) {
                List<InetAddress> addresses = new ArrayList<>();
                for (LinkAddress address : link.getLinkAddresses()) {
                    addresses.add(address.getAddress());
                }
                device.addresses = addresses;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No network state", e);
        }
        try {
            TelephonyManager phone = app.getSystemService(TelephonyManager.class);
            if (phone != null) {
                int data = SubscriptionManager.getDefaultDataSubscriptionId();
                if (data != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    phone = phone.createForSubscriptionId(data);
                }
                device.networkCountry = nonNull(phone.getNetworkCountryIso());
                device.roaming = phone.isNetworkRoaming();
                device.simCountry = nonNull(phone.getSimCountryIso());
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No mobile network state", e);
        }
        try {
            // "001" (the world) for Etc/UTC and the like: no country
            device.zoneCountry = nonNull(android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().getID()));
        } catch (RuntimeException e) {
            device.zoneCountry = "";
        }
        return device;
    }

    @NonNull
    private static String nonNull(@Nullable String value) {
        return value == null ? "" : value;
    }
}
