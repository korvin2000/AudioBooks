package com.fanok.audiobooks.diagnostics;

import android.app.ActivityManager;
import android.app.NotificationManager;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.PowerManager;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.Iterator;
import java.util.TreeSet;

/** Read-only snapshot of this application's permissions and standard Android access/power policy. */
final class DiagnosticAccess {
    private DiagnosticAccess() {}

    static JSONObject capture(Context c) {
        JSONObject out = new JSONObject(), permissions = new JSONObject(), policy = new JSONObject();
        put(out, "permissions", permissions);
        put(out, "system_policy", policy);
        put(out, "permission_scan_ok", false);
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo info = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
            if (info.requestedPermissions != null) {
                for (String name : new TreeSet<>(Arrays.asList(info.requestedPermissions))) {
                    Object granted = JSONObject.NULL;
                    try {
                        granted = pm.checkPermission(name, c.getPackageName()) == PackageManager.PERMISSION_GRANTED;
                    } catch (Exception ignored) {}
                    put(permissions, name, granted);
                }
            }
            put(out, "permission_scan_ok", true);
        } catch (Exception ignored) {}

        // Standard Android signals, not every OEM-specific optimizer or AppOp.
        put(policy, "battery_optimization_exempt", JSONObject.NULL);
        put(policy, "power_save_mode", JSONObject.NULL);
        put(policy, "device_idle_mode", JSONObject.NULL);
        put(policy, "background_restricted", JSONObject.NULL);
        put(policy, "standby_bucket", JSONObject.NULL);
        put(policy, "notifications_enabled", JSONObject.NULL);
        put(policy, "data_saver_status", JSONObject.NULL);
        put(policy, "can_request_package_installs", JSONObject.NULL);
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null) put(policy, "battery_optimization_exempt", pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        } catch (Exception ignored) {}
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                put(policy, "power_save_mode", pm.isPowerSaveMode());
                put(policy, "device_idle_mode", pm.isDeviceIdleMode());
            }
        } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) put(policy, "background_restricted", am.isBackgroundRestricted());
            } catch (Exception ignored) {}
            try {
                UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
                if (um != null) put(policy, "standby_bucket", um.getAppStandbyBucket());
            } catch (Exception ignored) {}
        }
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) put(policy, "notifications_enabled", nm.areNotificationsEnabled());
        } catch (Exception ignored) {}
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                int status = cm.getRestrictBackgroundStatus();
                String value = status == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED ? "disabled"
                        : status == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED ? "whitelisted"
                        : status == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED ? "enabled" : "unknown";
                put(policy, "data_saver_status", value);
            }
        } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                put(policy, "can_request_package_installs", c.getPackageManager().canRequestPackageInstalls());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static void put(JSONObject obj, String key, Object value) {
        try { obj.put(key, value); } catch (Exception ignored) {}
    }

    private static String yesNo(Object v) {
        return Boolean.TRUE.equals(v) ? "да" : Boolean.FALSE.equals(v) ? "нет" : "нет данных";
    }

    static void appendSummary(StringBuilder text, String title, JSONObject a) {
        text.append("\n").append(title).append(":\n");
        if (a == null) {
            text.append("Нет данных (этот отчёт создан без сбора статусов доступа).\n");
            return;
        }
        JSONObject permissions = a.optJSONObject("permissions"), policy = a.optJSONObject("system_policy");
        text.append("Разрешения, запрошенные приложением (статус PackageManager):\n");
        if (!a.optBoolean("permission_scan_ok") || permissions == null) {
            text.append("  нет данных\n");
        } else if (permissions.length() == 0) {
            text.append("  нет запрошенных разрешений\n");
        } else {
            Iterator<String> keys = permissions.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = permissions.opt(key);
                text.append("  ").append(key).append(": ").append(Boolean.TRUE.equals(value) ? "предоставлено"
                        : Boolean.FALSE.equals(value) ? "не предоставлено" : "нет данных").append("\n");
            }
        }
        if (policy != null) {
            text.append("Исключение из оптимизации батареи для приложения: ").append(yesNo(policy.opt("battery_optimization_exempt"))).append("\n");
            text.append("Режим энергосбережения устройства: ").append(yesNo(policy.opt("power_save_mode"))).append("\n");
            text.append("Активный Doze (режим простоя): ").append(yesNo(policy.opt("device_idle_mode"))).append("\n");
            text.append("Фоновые ограничения приложения: ").append(yesNo(policy.opt("background_restricted"))).append("\n");
            text.append("Standby bucket: ").append(policy.optString("standby_bucket","нет данных")).append("\n");
            text.append("Уведомления приложения разрешены: ").append(yesNo(policy.opt("notifications_enabled"))).append("\n");
            text.append("Ограничение фонового трафика: ").append(policy.optString("data_saver_status","нет данных")).append("\n");
            text.append("Разрешена установка APK этим приложением: ").append(yesNo(policy.opt("can_request_package_installs"))).append("\n");
        }
        text.append("Статус разрешения не гарантирует, что соответствующая операция доступна во всех контекстах; OEM-ограничения могут быть не видны Android API. Настройки не изменялись.\n");
    }
}
