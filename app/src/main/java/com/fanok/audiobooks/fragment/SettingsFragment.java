package com.fanok.audiobooks.fragment;

import static android.os.Build.VERSION.SDK_INT;
import static android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.SearchRecentSuggestions;
import android.util.Log;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;
import androidx.preference.CheckBoxPreference;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;
import com.fanok.audiobooks.App;
import com.fanok.audiobooks.AppThemes;
import com.fanok.audiobooks.Consts;
import com.fanok.audiobooks.MySuggestionProvider;
import com.fanok.audiobooks.R;
import com.fanok.audiobooks.FontScale;
import com.fanok.audiobooks.activity.ActivityImport;
import com.fanok.audiobooks.activity.ClearSavedActivity;
import com.fanok.audiobooks.activity.MainActivity;
import com.fanok.audiobooks.activity.ParentalControlActivity;
import com.fanok.audiobooks.adapter.ListFocus;
import com.fanok.audiobooks.download.StoreLocation;
import com.fanok.audiobooks.model.AudioDBModel;
import com.fanok.audiobooks.model.AudioListDBModel;
import com.fanok.audiobooks.model.BooksDBModel;
import com.fanok.audiobooks.model.FavoritePeople;
import com.fanok.audiobooks.net.AppProxy;
import com.fanok.audiobooks.net.ProxyFinder;
import com.fanok.audiobooks.pojo.BackupPOJO;
import com.fanok.audiobooks.service.SkipSilenceProcessor;
import com.fanok.audiobooks.pojo.BookPOJO;
import com.fanok.audiobooks.pojo.StorageUtil;
import com.fanok.audiobooks.presenter.FavoritePresenter;
import com.fanok.audiobooks.search.Provider;
import com.fanok.audiobooks.search.Sources;
import com.fanok.audiobooks.update.Updater;
import com.fanok.audiobooks.util.DownloadStorageHelper;

import com.google.android.material.navigation.NavigationView;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;


import org.jetbrains.annotations.NotNull;
import pub.devrel.easypermissions.EasyPermissions;

public class SettingsFragment extends PreferenceFragmentCompat implements
        SharedPreferences.OnSharedPreferenceChangeListener, EasyPermissions.PermissionCallbacks {

    /** The "Управление источниками" entry ({@link SourcesDialogFragment}). */
    private static final String SOURCES_DIALOG = "sources_dialog";
    /** The "Активные источники" entry ({@link SourceCountDialogFragment}). */
    private static final String SOURCES_COUNT = "sources_count";
    /** An argument of {@link #withSourcesDialog}: open the sources dialog over the screen, once. */
    private static final String ARG_OPEN_SOURCES = "openSourcesDialog";
    /** An argument of {@link #withSourcesDialog(boolean)}: the sources dialog starts "Автоподбор" as it opens. */
    private static final String ARG_AUTO_RANK = "autoRankSources";

    /** "Источники и сеть" with the sources dialog open: where the source screens send "Управление источниками". */
    @NonNull
    public static SettingsFragment withSourcesDialog() {
        return withSourcesDialog(false);
    }

    /** {@link #withSourcesDialog()}; with {@code autoRank} the dialog starts "Автоподбор" as it opens. */
    @NonNull
    public static SettingsFragment withSourcesDialog(boolean autoRank) {
        SettingsFragment fragment = new SettingsFragment();
        Bundle args = new Bundle();
        args.putString("rootKey", "group_sources");
        args.putBoolean(ARG_OPEN_SOURCES, true);
        args.putBoolean(ARG_AUTO_RANK, autoRank);
        fragment.setArguments(args);
        return fragment;
    }

    /** The nested PreferenceScreen {@code rootKey} of the settings, as {@link #onNavigateToScreen} opens it. */
    @NonNull
    public static SettingsFragment withRoot(@NonNull String rootKey) {
        SettingsFragment fragment = new SettingsFragment();
        Bundle args = new Bundle();
        args.putString("rootKey", rootKey);
        fragment.setArguments(args);
        return fragment;
    }

    private static final int EXTERNAL_STORAGE_PERMISSION_REQUEST_CODE = 342;

    /** TV: the remote's row, kept across this screen's views (a group opened over it) and re-creations (a theme). */
    private final ListFocus mListFocus = new ListFocus();

    private File pendingDiagnosticZip;
    private final ActivityResultLauncher<Intent> saveDiagnosticLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                File zip=pendingDiagnosticZip; pendingDiagnosticZip=null;
                if(zip==null || result.getResultCode()!=android.app.Activity.RESULT_OK || result.getData()==null || result.getData().getData()==null || getContext()==null)return;
                Context app=requireContext().getApplicationContext();
                Uri uri=result.getData().getData();
                new Thread(()->{
                    try(java.io.OutputStream out=app.getContentResolver().openOutputStream(uri)){
                        if(out==null)throw new IOException("No output");
                        copyDiagnosticZip(zip,out);
                        diagnosticToast(app,R.string.diag_saved);
                    }catch(Exception e){diagnosticToast(app,R.string.diag_export_failed);}
                },"diagnostic-save").start();
            });

    private void refreshDiagnosticSummary(){
        Preference pref=findPreference("xlog_diagnostic_entry");
        if(pref!=null)pref.setSummary(com.fanok.audiobooks.diagnostics.Diag.active()?R.string.diag_recording:R.string.diag_idle);
    }

    private void showDiagnosticDialog(){
        Context c=requireContext();
        boolean active=com.fanok.audiobooks.diagnostics.Diag.active();
        String[] items=active?new String[]{getString(R.string.diag_stop)}:
                new String[]{getString(R.string.diag_start),getString(R.string.diag_last_report)};
        new AlertDialog.Builder(c).setTitle(R.string.diag_title).setItems(items,(d,which)->{
            if(active) {
                com.fanok.audiobooks.diagnostics.Diag.stop();
                refreshDiagnosticSummary();
                showDiagnosticReportDialog();
            }else if(which==0){
                new AlertDialog.Builder(c).setTitle(R.string.diag_confirm_start)
                    .setMessage(R.string.diag_start_message)
                    .setPositiveButton(R.string.diag_start,(x,y)->{
                        boolean ok=com.fanok.audiobooks.diagnostics.Diag.start(c);
                        refreshDiagnosticSummary();
                        Toast.makeText(c,ok?R.string.diag_started:R.string.diag_start_failed,Toast.LENGTH_SHORT).show();
                    }).setNegativeButton(android.R.string.cancel,null).show();
            }else showDiagnosticReportDialog();
        }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void showDiagnosticReportDialog(){
        Context c=requireContext();
        if(!com.fanok.audiobooks.diagnostics.Diag.hasReport(c)){
            Toast.makeText(c,R.string.diag_no_report,Toast.LENGTH_SHORT).show(); return;
        }
        View content=getLayoutInflater().inflate(R.layout.dialog_diagnostic_report,null);
        android.widget.TextView status=content.findViewById(R.id.diag_report_status);
        long duration=com.fanok.audiobooks.diagnostics.Diag.lastDuration(c);
        int events=com.fanok.audiobooks.diagnostics.Diag.lastEvents(c);
        status.setText(duration>=0 && events>=0 ? getString(R.string.diag_report_status, duration/1000,events) : getString(R.string.diag_report_ready));
        android.widget.EditText text=content.findViewById(R.id.diag_description_input);
        androidx.appcompat.app.AlertDialog dialog=new com.google.android.material.dialog.MaterialAlertDialogBuilder(c)
                .setTitle(R.string.diag_report).setView(content).create();
        content.findViewById(R.id.diag_save_action).setOnClickListener(v->{
            String note=text.getText().toString();dialog.dismiss();prepareDiagnosticReport(note,true);
        });
        content.findViewById(R.id.diag_share_action).setOnClickListener(v->{
            String note=text.getText().toString();dialog.dismiss();prepareDiagnosticReport(note,false);
        });
        content.findViewById(R.id.diag_close_action).setOnClickListener(v->dialog.dismiss());
        dialog.show();
    }

    private void prepareDiagnosticReport(String note,boolean save){
        Context app=requireContext().getApplicationContext();
        new Thread(()->{
            try{
                File zip=com.fanok.audiobooks.diagnostics.Diag.export(app,note);
                if(save && Build.VERSION.SDK_INT>=29){
                    saveDiagnosticToDownloads(app,zip);
                    diagnosticToast(app,R.string.diag_saved);
                    return;
                }
                if(getActivity()==null)return;
                getActivity().runOnUiThread(()->{
                    if(!isAdded())return;
                    if(save){
                        pendingDiagnosticZip=zip;
                        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/zip").putExtra(Intent.EXTRA_TITLE,zip.getName());
                        saveDiagnosticLauncher.launch(intent);
                    }else{
                        Uri uri=androidx.core.content.FileProvider.getUriForFile(app,app.getPackageName()+".diagnostics",zip);
                        Intent intent=new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri);
                        intent.setClipData(android.content.ClipData.newRawUri("diagnostic report",uri));
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(intent,getString(R.string.diag_share)));
                    }
                });
            }catch(Exception e){diagnosticToast(app,R.string.diag_export_failed);}
        },"diagnostic-export").start();
    }

    private static void diagnosticToast(Context c,int message){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->Toast.makeText(c,message,Toast.LENGTH_SHORT).show());
    }
    private static void copyDiagnosticZip(File zip,java.io.OutputStream out)throws IOException{
        try(java.io.InputStream in=new FileInputStream(zip)){
            byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
        }
    }

    @androidx.annotation.RequiresApi(29)
    private static void saveDiagnosticToDownloads(Context c,File zip)throws IOException{
        android.content.ContentResolver resolver=c.getContentResolver();
        android.content.ContentValues values=new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,zip.getName());
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"application/zip");
        values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/");
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new IOException("Cannot create report");
        boolean ok=false;
        try{
            try(java.io.OutputStream out=resolver.openOutputStream(uri)){
                if(out==null)throw new IOException("Cannot open report");
                copyDiagnosticZip(zip,out);
            }
            android.content.ContentValues ready=new android.content.ContentValues();
            ready.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);
            if(resolver.update(uri,ready,null,null)<=0)throw new IOException("Cannot finalize report");
            ok=true;
        }finally{
            if(!ok)resolver.delete(uri,null,null);
        }
    }

    private final ActivityResultLauncher<Intent> createBackupLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    Uri uri = result.getData().getData();
                    Context context = getContext();
                    if (context == null) return;
                    new Thread(() -> {
                        int skipped = -1;
                        try (java.io.OutputStream os = context.getContentResolver().openOutputStream(uri)) {
                            if (os != null) {
                                skipped = performBackupToStream(context, os);
                            }
                        } catch (Exception e) {
                            Log.e("SettingsFragment", "Error writing backup to URI", e);
                        }
                        int finalSkipped = skipped;
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> {
                                Toast.makeText(getContext(), backupResultMessage(finalSkipped),
                                        Toast.LENGTH_SHORT).show();
                            });
                        }
                    }).start();
                }
            });

    private final ActivityResultLauncher<Intent> restoreBackupLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    Uri uri = result.getData().getData();
                    Context context = getContext();
                    if (context == null) return;
                    new Thread(() -> {
                        boolean success = false;
                        try (java.io.InputStream is = context.getContentResolver().openInputStream(uri)) {
                            if (is != null) {
                                success = performRestoreFromStream(context, is);
                            }
                        } catch (Exception e) {
                            Log.e("SettingsFragment", "Error reading restore from URI", e);
                        }
                        boolean finalSuccess = success;
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> {
                                Toast.makeText(getContext(),
                                        finalSuccess ? getString(R.string.restored) : getString(R.string.error_restored),
                                        Toast.LENGTH_SHORT).show();
                            });
                        }
                    }).start();
                }
            });

    private final DialogInterface.OnClickListener mOnClickListener = (dialogInterface, i) -> {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            SimpleDateFormat formatForDateNow = new SimpleDateFormat("'AudioBook_backup_'yyyy_MM_dd_HH_mm_ss'.json'", Locale.forLanguageTag("UK"));
            intent.putExtra(Intent.EXTRA_TITLE, formatForDateNow.format(new Date()));
            createBackupLauncher.launch(intent);
        } catch (Exception e) {
            Context context = getContext();
            if (context != null) {
                new Thread(() -> {
                    String path = DownloadStorageHelper.getDownloadPath(context);
                    int skipped = backup(context, path);
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() -> {
                            Toast.makeText(getContext(), backupResultMessage(skipped),
                                    Toast.LENGTH_SHORT).show();
                        });
                    }
                }).start();
            }
        }
    };

    private final DialogInterface.OnClickListener restoreClickListnere = (dialogInterface, i) -> {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            restoreBackupLauncher.launch(intent);
        } catch (Exception e) {
            e.printStackTrace();
        }
    };

    /** The sources the search checkboxes were built for: they are rebuilt only when the active sources change. */
    private List<Provider> mSearchSources;

    /**
     * The source list and the search-source checkboxes are the active sources ({@link Sources}), in the user's order,
     * not the xml. The nested "source_search" screen is filled both as a child of the main screen (an empty screen is
     * not clickable) and when it is the screen shown; it is rebuilt when the active sources changed.
     */
    private void fillSources() {
        List<Provider> providers = Sources.active();
        ListPreference source = findPreference("sorce_books");
        if (source != null) {
            CharSequence[] titles = new CharSequence[providers.size()];
            CharSequence[] values = new CharSequence[providers.size()];
            for (int i = 0; i < providers.size(); i++) {
                titles[i] = providers.get(i).title;
                values[i] = providers.get(i).prefValue;
            }
            source.setEntries(titles);
            source.setEntryValues(values);
            // the sources dialog may have selected another source behind the preference's back
            Provider current = Provider.current();
            if (current != null) {
                source.setValue(current.prefValue);
            }
            source.setSummary(source.getEntry());
        }
        MultiSelectListPreference off = findPreference(Sources.PREF_DISABLED);
        if (off != null) {
            Provider[] all = Provider.values();
            CharSequence[] titles = new CharSequence[all.length];
            CharSequence[] values = new CharSequence[all.length];
            for (int i = 0; i < all.length; i++) {
                titles[i] = all[i].title;
                values[i] = all[i].prefValue;
            }
            Set<String> chosen = new HashSet<>();
            List<String> names = new ArrayList<>();
            for (Provider provider : Sources.disabled()) {
                chosen.add(provider.prefValue);
                names.add(provider.title);
            }
            off.setEntries(titles);
            off.setEntryValues(values);
            off.setValues(chosen);
            off.setSummary(names.isEmpty() ? getString(R.string.sources_disabled_none)
                    : getString(R.string.sources_disabled_summary, TextUtils.join(", ", names)));
        }
        PreferenceScreen search = findPreference("source_search");
        if (search == null && "source_search".equals(getPreferenceScreen().getKey())) {
            search = getPreferenceScreen();
        }
        if (search != null && !providers.equals(mSearchSources)) {
            mSearchSources = new ArrayList<>(providers);
            search.removeAll();
            for (Provider provider : providers) {
                CheckBoxPreference box = new CheckBoxPreference(search.getContext());
                box.setKey(provider.prefKey);
                box.setTitle(provider.title);
                box.setDefaultValue(true);
                search.addPreference(box);
            }
        }
    }

    /**
     * "Управление источниками": how many are active and how many take the proxy; the dialog does the rest. With it,
     * "Активные источники" ({@link SourceCountDialogFragment}).
     */
    private void initSourcesEntry() {
        Preference count = findPreference(SOURCES_COUNT);
        if (count != null) {
            count.setSummary(SourceCountDialogFragment.summary(count.getContext()));
            count.setOnPreferenceClickListener(preference -> {
                if (getChildFragmentManager().findFragmentByTag(SourceCountDialogFragment.TAG) == null) {
                    new SourceCountDialogFragment().show(getChildFragmentManager(), SourceCountDialogFragment.TAG);
                }
                return true;
            });
        }
        Preference entry = findPreference(SOURCES_DIALOG);
        if (entry == null) {
            return;
        }
        int proxied = 0;
        for (Provider provider : Sources.active()) {
            if (!AppProxy.isDirect(provider)) {
                proxied++;
            }
        }
        entry.setSummary(getString(R.string.sources_entry_summary, Sources.activeCount(), Sources.all().size(),
                proxied));
        entry.setOnPreferenceClickListener(preference -> {
            if (getChildFragmentManager().findFragmentByTag(SourcesDialogFragment.TAG) == null) {
                new SourcesDialogFragment().show(getChildFragmentManager(), SourcesDialogFragment.TAG);
            }
            return true;
        });
    }

    @Override
    public void onNavigateToScreen(PreferenceScreen preferenceScreen) {
        SettingsFragment settingsFragment = new SettingsFragment();
        Bundle args = new Bundle();
        args.putString("rootKey", preferenceScreen.getKey());
        settingsFragment.setArguments(args);
        if (getActivity() != null) {
            getActivity().getSupportFragmentManager()
                    .beginTransaction()
                    .replace(getId(), settingsFragment)
                    .addToBackStack(null)
                    .commit();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        // Set up a listener whenever a key changes
        getPreferenceScreen().getSharedPreferences()
                .registerOnSharedPreferenceChangeListener(this);
        ProxyFinder.get(requireContext()).addListener(proxyListener);
        updateProxySummary();
        // back from the drawer's sources or another screen: the active sources and the selection may have changed
        fillSources();
        initSourcesEntry();

        MainActivity activity = (MainActivity) getActivity();
        if (activity != null) {
            // a group shows its own name; here, not in onCreatePreferences, so Back from a group restores the title
            CharSequence group = getArguments() != null ? getPreferenceScreen().getTitle() : null;
            activity.setTitle(group != null ? group : getString(R.string.menu_settings));
            NavigationView navigationView = activity.getNavigationView();
            if (navigationView != null) {
                navigationView.setCheckedItem(R.id.nav_settings);
            } else {
                activity.highlightNav(R.id.layout_nav_settings);
            }
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mListFocus.restore(this, savedInstanceState);
    }

    @Override
    public void onPause() {
        super.onPause();
        mListFocus.onPause(this);
        // Unregister the listener whenever a key changes
        getPreferenceScreen().getSharedPreferences()
                .unregisterOnSharedPreferenceChangeListener(this);
        ProxyFinder.get(requireContext()).removeListener(proxyListener);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        mListFocus.onSaveInstanceState(outState);
    }

    @Override
    public void onDestroyView() {
        mListFocus.onDestroyView();
        super.onDestroyView();
    }

    /** The proxy entry's summary follows the mode and the automatic search while the settings are visible. */
    private final ProxyFinder.Listener proxyListener = state -> updateProxySummary();

    private void updateProxySummary() {
        Preference proxy = findPreference(AppProxy.PREF);
        Context context = getContext();
        if (proxy != null && context != null) {
            proxy.setSummary(ProxyDialogFragment.summary(context));
        }
    }

    private final ActivityResultLauncher<String> requestPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                   showAllert(requireContext(), R.string.confirm_backup, mOnClickListener);
                } else {
                    Toast.makeText(getContext(),
                            getString(R.string.worning_not_allowed_write_storege),
                            Toast.LENGTH_LONG).show();
                }
            });

    @UnstableApi
    @SuppressLint("InlinedApi")
    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        if (getArguments() != null) {
            String key = getArguments().getString("rootKey");
            setPreferencesFromResource(R.xml.preferences, key);
        } else {
            setPreferencesFromResource(R.xml.preferences, rootKey);
        }
        PreferenceManager.setDefaultValues(
                requireActivity().getApplicationContext(), R.xml.preferences,
                false);
        if (rootKey==null && getArguments()==null) {
            Preference diagnostic=new Preference(requireContext());
            diagnostic.setKey("xlog_diagnostic_entry");
            diagnostic.setPersistent(false);
            diagnostic.setTitle(R.string.diag_title);
            diagnostic.setSummary(com.fanok.audiobooks.diagnostics.Diag.active()?R.string.diag_recording:R.string.diag_idle);
            diagnostic.setOnPreferenceClickListener(pref->{showDiagnosticDialog();return true;});
            getPreferenceScreen().addPreference(diagnostic);
        }
        fillSources(); // before the summaries: the source list's summary is its chosen entry
        initSummary(getPreferenceScreen());
        initSourcesEntry();
        if (savedInstanceState == null && getArguments() != null && getArguments().getBoolean(ARG_OPEN_SOURCES)
                && getChildFragmentManager().findFragmentByTag(SourcesDialogFragment.TAG) == null) {
            (getArguments().getBoolean(ARG_AUTO_RANK) ? SourcesDialogFragment.autoRanking()
                    : new SourcesDialogFragment()).show(getChildFragmentManager(), SourcesDialogFragment.TAG);
        }
        getChildFragmentManager().setFragmentResultListener(SourcesDialogFragment.RESULT_CLOSED, this,
                (requestKey, result) -> {
                    fillSources();
                    initSourcesEntry();
                });

        preferenceChangeListner("pref_theme", (preference, newValue) -> {
            // the value is stored after this returns; apply night mode and restart once it is
            Context context = requireContext().getApplicationContext();
            requireActivity().getWindow().getDecorView().post(() -> {
                AppThemes.applyNightMode(context);
                if (getActivity() != null) {
                    // dark and black share a night mode, so the restart is not implied
                    getActivity().recreate();
                }
            });
            return true;
        });

        // the folded player keeps chapters or rewind/forward beside play: the last of the two stays on
        Preference.OnPreferenceChangeListener oneOn = (preference, newValue) -> {
            CheckBoxPreference other = findPreference(
                    "seekButtonsPref".equals(preference.getKey()) ? "chapterButtonsPref" : "seekButtonsPref");
            if (Boolean.TRUE.equals(newValue) || other != null && other.isChecked()) {
                return true;
            }
            Toast.makeText(requireContext(), R.string.player_buttons_none, Toast.LENGTH_SHORT).show();
            return false;
        };
        preferenceChangeListner("chapterButtonsPref", oneOn);
        preferenceChangeListner("seekButtonsPref", oneOn);

        SliderPreference fontScale = findPreference(FontScale.PREF);
        if (fontScale != null) {
            fontScale.setFormatter(value -> getString(R.string.font_scale_value, Math.round(value)));
        }
        preferenceChangeListner(FontScale.PREF, (preference, newValue) -> {
            // stored after this returns: then every screen is built anew at the new size
            requireActivity().getWindow().getDecorView().post(App::recreateActivities);
            return true;
        });

        SliderPreference skipSilenceLevel = findPreference(SkipSilenceProcessor.PREF_LEVEL);
        if (skipSilenceLevel != null) {
            String[] levels = getResources().getStringArray(R.array.skip_silence_levels);
            skipSilenceLevel.setFormatter(value -> levels[Math.round(value) - SkipSilenceProcessor.MIN_LEVEL]);
        }

        preferenceChangeListner("bufferSize", (preference, newValue) -> {
            String value = (String) newValue;
            if (value.equals("0")) return false;
            return value.matches("\\d{1,3}");
        });

        preferenceChangeListner(Sources.PREF_DISABLED, (preference, newValue) -> {
            Set<Provider> off = EnumSet.noneOf(Provider.class);
            for (Provider provider : Provider.values()) {
                if (((Set<?>) newValue).contains(provider.prefValue)) {
                    off.add(provider);
                }
            }
            if (!Sources.setDisabled(preference.getSharedPreferences(), off)) {
                Toast.makeText(preference.getContext(), R.string.sources_disabled_all, Toast.LENGTH_SHORT).show();
                return false;
            }
            return true; // the summary and the lists follow the stored text (onSharedPreferenceChanged)
        });

        preferenceChangeListner("sorce_books", (preference, newValue) -> {
            Provider chosen = null;
            for (Provider provider : Provider.values()) {
                if (provider.prefValue.equals(newValue.toString())) {
                    chosen = provider;
                }
            }
            if (!Sources.isActive(chosen)) {
                fillSources(); // the list was filled before the active sources changed: only the active ones now
                return false;
            }
            Consts.setSOURCE(newValue.toString());
            return true;
        });

        preferenceClickListner("clear_history_search", preference -> {
            showAllert(preference.getContext(), R.string.confirm_clear_history_search,
                    (dialogInterface, i) -> {
                        SearchRecentSuggestions suggestions = new SearchRecentSuggestions(
                                preference.getContext(),
                                MySuggestionProvider.AUTHORITY, MySuggestionProvider.MODE);
                        suggestions.clearHistory();
                        // the saved last search holds the queries too
                        new com.fanok.audiobooks.search.SearchSnapshot.Store(
                                com.fanok.audiobooks.presenter.SearchbalePresenter.snapshotDir(
                                        preference.getContext())).clear();
                    });
            return true;
        });

        // database work on the storage worker, never on the main thread (DATA-07)
        preferenceClickListner("clear_history", preference -> {
            final Context app = preference.getContext().getApplicationContext();
            showAllert(preference.getContext(), R.string.confirm_clear_history,
                    (dialogInterface, i) -> FavoritePresenter.clearTable(app, Consts.TABLE_HISTORY, null));
            return true;
        });

        preferenceClickListner("clear_favorite", preference -> {
            final Context app = preference.getContext().getApplicationContext();
            showAllert(preference.getContext(), R.string.confirm_clear_favorite,
                    (dialogInterface, i) -> FavoritePresenter.clearTable(app, Consts.TABLE_FAVORITE, null));
            return true;
        });

        preferenceClickListner("clear_audio_list", preference -> {
            final Context app = preference.getContext().getApplicationContext();
            showAllert(preference.getContext(), R.string.confirm_clear_audio_list,
                    (dialogInterface, i) -> DownloadStorageHelper.submit(() -> {
                        AudioListDBModel dbModel = new AudioListDBModel(app);
                        dbModel.clearAll();
                        dbModel.closeDB();
                    }));
            return true;
        });

        preferenceClickListner("clear_savind", preference -> {
            final Context app = preference.getContext().getApplicationContext();
            showAllert(preference.getContext(), R.string.confirm_clear_saved,
                    (dialogInterface, i) -> DownloadStorageHelper.submit(() -> {
                        // every saved book: rows and recorded copies; imported books lose rows only
                        BooksDBModel dbModel = new BooksDBModel(app);
                        List<String> urls = new ArrayList<>();
                        for (BookPOJO book : dbModel.getAllSaved()) {
                            if (book.getUrl() != null) {
                                urls.add(book.getUrl());
                            }
                        }
                        dbModel.closeDB();
                        DownloadStorageHelper.removeBooks(app, urls);
                    }));
            return true;
        });

        preferenceClickListner("parentalControl", preference -> {
            startActivity(new Intent(getContext(), ParentalControlActivity.class));
            return true;
        });

        preferenceClickListner("backup", preference -> {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                SimpleDateFormat formatForDateNow = new SimpleDateFormat("'AudioBook_backup_'yyyy_MM_dd_HH_mm_ss'.json'", Locale.forLanguageTag("UK"));
                intent.putExtra(Intent.EXTRA_TITLE, formatForDateNow.format(new Date()));
                createBackupLauncher.launch(intent);
            } catch (Exception e) {
                Toast.makeText(requireContext(), R.string.backup_not_created, Toast.LENGTH_SHORT).show();
            }
            return true;
        });

        preferenceClickListner(AppProxy.PREF, preference -> {
            if (getChildFragmentManager().findFragmentByTag(ProxyDialogFragment.TAG) == null) {
                new ProxyDialogFragment().show(getChildFragmentManager(), ProxyDialogFragment.TAG);
            }
            return true;
        });
        getChildFragmentManager().setFragmentResultListener(ProxyDialogFragment.RESULT_CLOSED, this,
                (requestKey, result) -> updateProxySummary());
        preferenceClickListner("pref_proxy_custom", preference -> {
            if (getChildFragmentManager().findFragmentByTag(CustomProxyDialogFragment.TAG) == null) {
                new CustomProxyDialogFragment().show(getChildFragmentManager(), CustomProxyDialogFragment.TAG);
            }
            return true;
        });
        // saving may have switched the built-in mode on or off
        getChildFragmentManager().setFragmentResultListener(CustomProxyDialogFragment.RESULT_CLOSED, this,
                (requestKey, result) -> updateProxySummary());
        updateProxySummary();

        boolean ignor;

        PowerManager pm = (PowerManager) requireContext().getSystemService(
                Context.POWER_SERVICE);
        if (pm != null) {

            if (ListFocus.isTv()) {
                ignor = true;
            } else {
                ignor = pm.isIgnoringBatteryOptimizations(requireContext().getPackageName());
            }
        } else {
            ignor = true;
        }

        if (ignor) {
            Preference preference = findPreference("reqest_ignor_battery_optimizetion");
            if (preference != null) {
                preference.setVisible(false);
            }
        } else {
            preferenceClickListner("reqest_ignor_battery_optimizetion",
                    preference -> {
                        try {
                            startActivity(new Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (ActivityNotFoundException e) {
                            new StorageUtil(requireContext()).storeBattaryOptimizeDisenbled(true);
                        }
                        return true;
                    });
        }

        preferenceClickListner("restore", preference -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                restoreBackupLauncher.launch(intent);
            } catch (Exception e) {
                Toast.makeText(requireContext(), R.string.error_restored, Toast.LENGTH_SHORT).show();
            }
            return true;
        });

        preferenceClickListner("import_kniga_v_uhe", preference -> {
            ActivityImport.startActivity(requireActivity(), Consts.IMPORT_SITE_KNIGA_V_UHE);
            return true;
        });

        preferenceClickListner("import_abook", preference -> {
            ActivityImport.startActivity(requireActivity(), Consts.IMPORT_SITE_ABOOK);
            return true;
        });

        preferenceClickListner("download", preference -> {
            ClearSavedActivity.startActivity(requireActivity());
            return true;
        });

        Preference downloadPathPref = findPreference(DownloadStorageHelper.PREF_DOWNLOAD_PATH);
        if (downloadPathPref != null) {
            downloadPathPref.setSummary(DownloadStorageHelper.getDownloadPath(requireContext()));
        }

        preferenceClickListner("pref_download_path", preference -> {
            showDownloadFolderDialog();
            return true;
        });

        Preference storePref = findPreference("pref_store_dir");
        if (storePref != null) {
            File store = App.getInstance().getDownloadCacheDir();
            storePref.setSummary(getString(R.string.store_dir_summary, store.getAbsolutePath(),
                    Formatter.formatShortFileSize(requireContext(), store.getUsableSpace())));
            storePref.setOnPreferenceClickListener(preference -> {
                showStoreDialog();
                return true;
            });
        }

        preferenceChangeListner(DownloadStorageHelper.PREF_AUTO_EXPORT, (preference, newValue) -> {
            if (Boolean.TRUE.equals(newValue)) {
                // once the value is stored: downloads completed while it was off go to the download folder now
                Context app = requireContext().getApplicationContext();
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> DownloadStorageHelper.exportPending(app));
            }
            return true;
        });
    }

    /** The volumes the download store can live on, the current one checked; another one moves it there. */
    private void showStoreDialog() {
        Context context = requireContext();
        List<StoreLocation.Volume> volumes = StoreLocation.volumes(context);
        File current = App.getInstance().getDownloadCacheDir();
        CharSequence[] items = new CharSequence[volumes.size()];
        int checked = -1;
        for (int i = 0; i < items.length; i++) {
            StoreLocation.Volume volume = volumes.get(i);
            items[i] = getString(R.string.store_volume_item,
                    getString(volume.removable ? R.string.store_volume_removable : R.string.store_volume_primary),
                    Formatter.formatShortFileSize(context, volume.freeBytes()), volume.store.getAbsolutePath());
            if (volume.store.equals(current)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(context)
                .setTitle(R.string.store_dir_dialog)
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    File target = volumes.get(which).store;
                    if (!target.equals(current)) {
                        confirmStoreMove(current, target);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void confirmStoreMove(@NonNull File current, @NonNull File target) {
        final Context app = requireContext().getApplicationContext();
        DownloadStorageHelper.submit(() -> {
            long size = StoreLocation.size(current);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                Context context = getContext();
                if (context == null) {
                    return;
                }
                String where = target.getAbsolutePath();
                String message = size > 0
                        ? getString(R.string.store_move_confirm, Formatter.formatShortFileSize(context, size), where)
                        : getString(R.string.store_switch_confirm, where);
                new AlertDialog.Builder(context)
                        .setTitle(R.string.store_dir_dialog)
                        .setMessage(message)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.ok, (d, w) -> {
                            AlertDialog progress = new AlertDialog.Builder(context)
                                    .setMessage(R.string.store_moving)
                                    .setCancelable(false)
                                    .show();
                            StoreLocation.move(app, target, error -> {
                                try {
                                    if (progress.isShowing()) {
                                        progress.dismiss();
                                    }
                                } catch (IllegalArgumentException ignored) {
                                    // the activity was recreated meanwhile: the dialog's window went with it
                                }
                                Toast.makeText(app, error, Toast.LENGTH_LONG).show();
                            });
                        })
                        .show();
            });
        });
    }

    private void showDownloadFolderDialog() {
        Context context = getContext();
        if (context == null) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 101);
            }
        }

        // a picker per mounted volume (internal storage, SD card, USB): the system's picker opens on the internal
        // storage, where an SD card is reachable only through its side menu
        List<CharSequence> options = new ArrayList<>();
        List<Intent> pickers = new ArrayList<>();
        if (SDK_INT >= Build.VERSION_CODES.Q) {
            android.os.storage.StorageManager storage = context.getSystemService(android.os.storage.StorageManager.class);
            for (android.os.storage.StorageVolume volume : storage != null ? storage.getStorageVolumes()
                    : new ArrayList<android.os.storage.StorageVolume>()) {
                if (Environment.MEDIA_MOUNTED.equals(volume.getState())) {
                    options.add("Выбрать папку: " + volume.getDescription(context));
                    pickers.add(volume.createOpenDocumentTreeIntent());
                }
            }
        }
        if (pickers.isEmpty()) {
            options.add("Выбрать папку (Проводник)");
            pickers.add(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE));
        }
        options.add("Сбросить на стандартную");
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle("Папка для скачивания");
        builder.setItems(options.toArray(new CharSequence[0]), (dialog, which) -> {
            if (which < pickers.size()) {
                if (!DownloadStorageHelper.openFolderPicker(folderPickerLauncher, pickers.get(which))) {
                    showFallbackFolderSelectionDialog(context);
                }
            } else {
                DownloadStorageHelper.resetToDefault(context);
                Preference pref = findPreference(DownloadStorageHelper.PREF_DOWNLOAD_PATH);
                if (pref != null) {
                    pref.setSummary(DownloadStorageHelper.getDownloadPath(context));
                }
                DownloadStorageHelper.scanAndImportDownloadedBooks(context.getApplicationContext());
                Toast.makeText(context, "Сброшено на стандартную папку", Toast.LENGTH_SHORT).show();
            }
        });
        builder.show();
    }

    private void showFallbackFolderSelectionDialog(Context context) {
        java.util.List<DownloadStorageHelper.StorageOption> options = DownloadStorageHelper.getAvailableStorageOptions(context);
        ArrayList<String> titles = new ArrayList<>();
        for (DownloadStorageHelper.StorageOption opt : options) {
            titles.add(opt.title + "\n" + opt.path);
        }
        titles.add("✏️ Указать свой путь вручную");

        new AlertDialog.Builder(context)
                .setTitle("Выберите место для скачивания книг")
                .setItems(titles.toArray(new CharSequence[0]), (dialog, which) -> {
                    if (which < options.size()) {
                        DownloadStorageHelper.StorageOption selected = options.get(which);
                        File dir = new File(selected.path);
                        if (!dir.exists()) {
                            dir.mkdirs();
                        }
                        DownloadStorageHelper.saveDownloadPath(context, selected.path);
                        Preference pref = findPreference(DownloadStorageHelper.PREF_DOWNLOAD_PATH);
                        if (pref != null) {
                            pref.setSummary(DownloadStorageHelper.getDownloadPath(context));
                        }
                        DownloadStorageHelper.scanAndImportDownloadedBooks(context.getApplicationContext());
                        Toast.makeText(context, "Папка установлена: " + selected.path, Toast.LENGTH_LONG).show();
                    } else {
                        showManualPathInputDialog(context);
                    }
                })
                .show();
    }

    private void showManualPathInputDialog(Context context) {
        android.widget.EditText input = new android.widget.EditText(context);
        input.setHint("/storage/emulated/0/Download/AudioBooks");
        input.setText(DownloadStorageHelper.getDownloadPath(context));
        new AlertDialog.Builder(context)
                .setTitle("Укажите путь к папке")
                .setView(input)
                .setPositiveButton("ОК", (dialog, which) -> {
                    String path = input.getText().toString().trim();
                    if (!path.isEmpty()) {
                        File dir = new File(path);
                        if (!dir.exists()) {
                            dir.mkdirs();
                        }
                        DownloadStorageHelper.saveDownloadPath(context, path);
                        Preference pref = findPreference(DownloadStorageHelper.PREF_DOWNLOAD_PATH);
                        if (pref != null) {
                            pref.setSummary(DownloadStorageHelper.getDownloadPath(context));
                        }
                        DownloadStorageHelper.scanAndImportDownloadedBooks(context.getApplicationContext());
                        Toast.makeText(context, "Папка установлена: " + path, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private final ActivityResultLauncher<Intent> folderPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                try {
                    if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                        Context context = getContext();
                        if (context != null) {
                            DownloadStorageHelper.saveDownloadUri(context.getApplicationContext(), result.getData());
                            Preference pref = findPreference(DownloadStorageHelper.PREF_DOWNLOAD_PATH);
                            if (pref != null) {
                                pref.setSummary(DownloadStorageHelper.getDownloadPath(context));
                            }
                            DownloadStorageHelper.scanAndImportDownloadedBooks(context.getApplicationContext());
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });

    @Override
    public void onPermissionsGranted(int requestCode, @NonNull List<String> perms) {
        if (requestCode == EXTERNAL_STORAGE_PERMISSION_REQUEST_CODE) {
            showAllert(requireContext(), R.string.confirm_restore,
                    restoreClickListnere);
        }
    }

    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences,
            String key) {
        if (com.fanok.audiobooks.diagnostics.Diag.active() && key != null
                && !com.fanok.audiobooks.diagnostics.Diag.knownSetting(key) && findPreference(key) != null) {
            com.fanok.audiobooks.diagnostics.Diag.unknownSettingChanged(getPreferenceScreen().getKey());
        }
        if (AppProxy.PREF_MODE.equals(key)) {
            updateProxySummary();
        }
        if (Updater.PREF.equals(key) && sharedPreferences.getBoolean(key, true) && getContext() != null) {
            Updater.check(getContext(), null); // switched on: the first check now, not at the next period
        }
        if ((Sources.PREF.equals(key) || Sources.PREF_DISABLED.equals(key)) && getView() != null) {
            // posted: the save that wrote the list moves the catalog source right after it (an undo too)
            getView().post(() -> {
                if (isAdded()) {
                    fillSources();
                    initSourcesEntry();
                }
            });
        }
        updatePrefSummary(findPreference(key));
    }

    /** Writes a backup; returns the number of unreadable rows left out, or -1 when nothing was written. */
    private int performBackupToStream(Context context, java.io.OutputStream os) {
        try {
            BackupPOJO backup = createBackup(context);
            Gson gson = new GsonBuilder().create();
            try (java.io.OutputStreamWriter writer = new java.io.OutputStreamWriter(os, java.nio.charset.StandardCharsets.UTF_8)) {
                writer.write(gson.toJson(backup));
                writer.flush();
            }
            return backup.getSkippedRows();
        } catch (Exception e) {
            Log.e("SettingsFragment", "Backup error", e);
            return -1;
        }
    }

    /** Every table restore reads, plus the format version; rows that cannot be read are skipped and counted. */
    private static BackupPOJO createBackup(Context context) {
        BooksDBModel booksDBModel = new BooksDBModel(context);
        AudioDBModel audioDBModel = new AudioDBModel(context);
        AudioListDBModel audioListDBModel = new AudioListDBModel(context);
        BackupPOJO backup = new BackupPOJO();
        backup.setBooksFavorite(booksDBModel.getAllFavorite());
        backup.setBooksHistory(booksDBModel.getAllHistory());
        backup.setBooksSaved(booksDBModel.getAllSaved());
        backup.setAudio(audioDBModel.getAll());
        backup.setAudioList(audioListDBModel.getAll());
        backup.setPeopleFavorite(FavoritePeople.get(context).backup());
        backup.setSkippedRows(booksDBModel.getSkippedRows() + audioDBModel.getSkippedRows());
        if (backup.getSkippedRows() > 0) {
            Log.w("SettingsFragment", "Backup left out " + backup.getSkippedRows() + " unreadable rows");
        }
        return backup;
    }

    private String backupResultMessage(int skipped) {
        if (skipped > 0) return getString(R.string.backup_created_skipped, skipped);
        return getString(skipped == 0 ? R.string.backup_created : R.string.backup_not_created);
    }

    private boolean performRestoreFromStream(Context context, java.io.InputStream is) {
        try {
            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append("\n");
                }
            }
            return restore(context, sb.toString());
        } catch (Exception e) {
            Log.e("SettingsFragment", "Restore error", e);
            return false;
        }
    }

    /** Returns the number of unreadable rows left out of the written file, or -1 when nothing was written. */
    private int backup(@NotNull Context context, @NotNull String dir) {
        BackupPOJO backup = createBackup(context);
        GsonBuilder builder = new GsonBuilder();
        Gson gson = builder.create();
        FileWriter writer;
        Date dateNow = new Date();
        SimpleDateFormat formatForDateNow = new SimpleDateFormat(
                "'AudioBook_backup_'yyyy_MM_dd_HH_mm_ss",
                Locale.forLanguageTag("UK"));

        String name = dir + "/" + formatForDateNow.format(dateNow) + ".json";

        try {
            File targetDir = new File(dir);
            if (!targetDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                targetDir.mkdirs();
            }
            writer = new FileWriter(name);
            writer.write(gson.toJson(backup));
            writer.close();
        } catch (IOException e) {
            try {
                Context ctx = getContext();
                if (ctx != null) {
                    File fallbackDir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (fallbackDir != null) {
                        if (!fallbackDir.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            fallbackDir.mkdirs();
                        }
                        name = fallbackDir.getAbsolutePath() + "/" + formatForDateNow.format(dateNow) + ".json";
                        writer = new FileWriter(name);
                        writer.write(gson.toJson(backup));
                        writer.close();
                        return backup.getSkippedRows();
                    }
                }
            } catch (Exception ignored) {}
            return -1;
        }

        return backup.getSkippedRows();
    }

    private void initSummary(Preference p) {
        if (p instanceof PreferenceGroup) {
            PreferenceGroup pGrp = (PreferenceGroup) p;
            for (int i = 0; i < pGrp.getPreferenceCount(); i++) {
                initSummary(pGrp.getPreference(i));
            }
        } else {
            updatePrefSummary(p);
        }
    }

    private void preferenceChangeListner(@NotNull String key,
            @NotNull Preference.OnPreferenceChangeListener change) {
        Preference preference = findPreference(key);
        if (preference != null) {
            preference.setOnPreferenceChangeListener(change);
        }
    }

    private void preferenceClickListner(@NotNull String key,
            @NotNull Preference.OnPreferenceClickListener click) {
        Preference preference = findPreference(key);
        if (preference != null) {
            preference.setOnPreferenceClickListener(click);
        }
    }

    private String readTextFile(File file) {
        StringBuilder myData = new StringBuilder();
        try {
            FileInputStream fis = new FileInputStream(file);
            DataInputStream in = new DataInputStream(fis);
            BufferedReader br = new BufferedReader(new InputStreamReader(in));

            String strLine;
            while ((strLine = br.readLine()) != null) {
                myData.append(strLine).append("\n");
            }
            br.close();
            in.close();
            fis.close();
        } catch (IOException e) {
            Log.e("login activity", "Can not read file: " + e);
        }
        return myData.toString();
    }

    /**
     * Validates the whole document first, then replaces every table it carries in one transaction, so a bad
     * file or a failed write leaves the database as it was. A table whose collection is absent is not touched.
     */
    private boolean restore(@NotNull Context context, @NotNull String file) {
        final BackupPOJO backup;
        try {
            backup = BackupPOJO.parse(file);
        } catch (BackupPOJO.InvalidBackupException e) {
            Log.w("SettingsFragment", "Backup rejected", e);
            return false;
        }
        BooksDBModel booksDBModel = new BooksDBModel(context);
        AudioDBModel audioDBModel = new AudioDBModel(context);
        AudioListDBModel audioListDBModel = new AudioListDBModel(context);
        com.fanok.audiobooks.room.AppDatabase database = booksDBModel.getDatabase();
        try {
            database.runInTransaction(() -> {
                if (backup.getBooksFavorite() != null) {
                    database.favoriteDao().deleteAll();
                    for (int i = 0; i < backup.getBooksFavorite().size(); i++) {
                        booksDBModel.addFavorite(backup.getBooksFavorite().get(
                                backup.getBooksFavorite().size() - 1 - i));
                    }
                }

                if (backup.getBooksHistory() != null) {
                    database.historyDao().deleteAll();
                    for (int i = 0; i < backup.getBooksHistory().size(); i++) {
                        // undated (0): restored rows show only in «За всё время», never as opened today
                        booksDBModel.addHistory(
                                backup.getBooksHistory().get(backup.getBooksHistory().size() - 1 - i), 0);
                    }
                }

                if (backup.getBooksSaved() != null) {
                    database.savedDao().deleteAll();
                    for (int i = 0; i < backup.getBooksSaved().size(); i++) {
                        booksDBModel.addSaved(
                                backup.getBooksSaved().get(backup.getBooksSaved().size() - 1 - i));
                    }
                }

                if (backup.getAudio() != null) {
                    database.audioDao().deleteAll();
                    for (int i = 0; i < backup.getAudio().size(); i++) {
                        audioDBModel.add(backup.getAudio().get(backup.getAudio().size() - 1 - i));
                    }
                }

                if (backup.getAudioList() != null) {
                    audioListDBModel.clearAll();
                    for (int i = 0; i < backup.getAudioList().size(); i++) {
                        audioListDBModel.add(backup.getAudioList().get(i));
                    }
                }

                if (backup.getPeopleFavorite() != null) {
                    FavoritePeople.replaceAll(database, backup.getPeopleFavorite());
                }
            });
            if (backup.getPeopleFavorite() != null) {
                FavoritePeople.get(context).reload();
            }
            return true;
        } catch (RuntimeException e) {
            Log.e("SettingsFragment", "Restore failed, database left unchanged", e);
            return false;
        }
    }

    private void showAllert(@NotNull Context context, int message,
            DialogInterface.OnClickListener onClickListener) {
        AlertDialog.Builder alert = new AlertDialog.Builder(context);
        alert.setTitle(R.string.app_name);
        alert.setMessage(message);
        alert.setPositiveButton(R.string.yes, onClickListener);
        alert.setCancelable(true);
        alert.setNegativeButton(R.string.cancel, null);
        alert.show();
    }

    private void updatePrefSummary(Preference p) {
        if (p instanceof ListPreference) {
            ListPreference listPref = (ListPreference) p;
            p.setSummary(DownloadStorageHelper.PREF_FOLDER_LAYOUT.equals(p.getKey())
                    ? getString(R.string.folder_layout_summary, listPref.getEntry())
                    : listPref.getEntry());
        } else if (p instanceof EditTextPreference) {
            EditTextPreference editTextPref = (EditTextPreference) p;
            if (p.getTitle().toString().toLowerCase().contains("password")) {
                p.setSummary("******");
            } else {
                p.setSummary(editTextPref.getText());
            }
        } else if (p instanceof MultiSelectListPreference) {
            MultiSelectListPreference multiSelectPref = (MultiSelectListPreference) p;
            Set<String> values = multiSelectPref.getValues();
            CharSequence[] entries = multiSelectPref.getEntries();
            CharSequence[] entryValues = multiSelectPref.getEntryValues();
            StringBuilder summary = new StringBuilder();
            boolean isFirst = true;
            for (String value : values) {
                for (int i = 0; i < entryValues.length; i++) {
                    if (entryValues[i].equals(value)) {
                        if (!isFirst) {
                            summary.append(", ");
                        }
                        summary.append(entries[i]);
                        isFirst = false;
                        break;
                    }
                }
            }
            p.setSummary(summary.toString());
        }
    }

    @Override
    public void onPermissionsDenied(int requestCode, @NonNull List<String> perms) {
        if (requestCode == EXTERNAL_STORAGE_PERMISSION_REQUEST_CODE) {
            Toast.makeText(getContext(), getString(R.string.worning_not_allowed_read_storege),
                    Toast.LENGTH_SHORT).show();
        }
    }

}
