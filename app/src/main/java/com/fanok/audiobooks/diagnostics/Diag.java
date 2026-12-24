package com.fanok.audiobooks.diagnostics;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.ApplicationInfo;
import android.app.ActivityManager;
import android.os.*;
import android.os.Process;
import android.net.*;
import android.util.DisplayMetrics;
import com.elvishew.xlog.LogLevel;
import com.elvishew.xlog.printer.file.FilePrinter;
import com.elvishew.xlog.printer.file.backup.FileSizeBackupStrategy;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class Diag {
 private static volatile String session;
 private static long started,baseCpu,baseRx,baseTx,baseGc;
 private static int count,dropped;
 private static FilePrinter printer;
 private static ScheduledExecutorService sampler;
 private static SharedPreferences activePrefs;
 private static Context activeContext;
 private static SharedPreferences observedSettings;
 private static SettingsTrace settingsTrace;
 private static SharedPreferences.OnSharedPreferenceChangeListener settingsListener;
 private static final EnumMap<FriendAction,Long> lastFriendAction=new EnumMap<>(FriendAction.class);
 private static long lastUnknownSetting;
 public static synchronized void unknownSettingChanged(String group) {
  if(!active())return;
  String safe;
  switch(group==null?"":group){
   case "group_appearance": case "book_toolbar": case "group_playback": case "player_buttons":
   case "group_sources": case "source_search": case "group_downloads": case "group_library":
   case "import": case "group_data": case "clear": case "group_general": safe=group;break;
   default:safe="other";
  }
  long now=SystemClock.elapsedRealtime();
  if(lastUnknownSetting!=0&&now-lastUnknownSetting<250)return;
  lastUnknownSetting=now;log("settings.changed","group="+safe+" value=redacted");
 }
 public static boolean knownSetting(String key){return SettingsTrace.known(key);}
 public static synchronized void friendAction(FriendAction action){friendAction(action,null);}
 public static synchronized void friendAction(FriendAction action,Boolean on){
  if(!active())return;
  long now=SystemClock.elapsedRealtime();Long last=lastFriendAction.get(action);
  if(on==null&&last!=null&&now-last<250)return;
  lastFriendAction.put(action,now);
  log("friends.action","action="+action.name()+(on==null?"":" enabled="+on));
 }
 private static void observeSettings(Context c){
  observedSettings=androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
  settingsTrace=new SettingsTrace(observedSettings.getAll());
  final String observedId=session;
  settingsListener=(prefs,key)->{
   synchronized(Diag.class){
    if(!observedId.equals(session)||settingsTrace==null||!SettingsTrace.known(key))return;
    String detail=settingsTrace.changed(key,prefs.getAll().get(key));
    if(detail!=null)log("settings.changed",detail);
   }
  };
  observedSettings.registerOnSharedPreferenceChangeListener(settingsListener);
 }
 private static void stopObservingSettings(){
  if(observedSettings!=null&&settingsListener!=null)observedSettings.unregisterOnSharedPreferenceChangeListener(settingsListener);
  observedSettings=null;settingsTrace=null;settingsListener=null;
 }

 private static final int LIMIT=6000;
 private Diag(){}
 public static String id(){return session;}
 public static boolean active(){return session!=null;}
 private static File logs(Context c){return new File(c.getCacheDir(),"diagnostic-logs");}
 private static SharedPreferences prefs(Context c){return c.getSharedPreferences("diagnostic_session",Context.MODE_PRIVATE);}
 public static long lastDuration(Context c){return prefs(c).getLong("last_duration_ms",-1);}
 public static int lastEvents(Context c){return prefs(c).getInt("last_event_count",-1);}
 private static long gcCount(){try{return Long.parseLong(Debug.getRuntimeStat("art.gc.gc-count"));}catch(Exception e){return -1;}}
 private static Object delta(long value,long initial){return value<0||initial<0||value<initial?JSONObject.NULL:value-initial;}
 private static String network(Context c){
  try{
   ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
   Network n=cm==null?null:cm.getActiveNetwork();NetworkCapabilities cap=n==null?null:cm.getNetworkCapabilities(n);
   if(cap==null)return "none_or_unavailable";
   ArrayList<String> t=new ArrayList<>();
   if(cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))t.add("wifi");
   if(cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))t.add("cellular");
   if(cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))t.add("ethernet");
   if(cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))t.add("vpn");
   if(cap.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH))t.add("bluetooth");
   return t.isEmpty()?"other":android.text.TextUtils.join(",",t);
  }catch(Exception e){return "unavailable";}
 }
 private static JSONObject environment(Context c){
  JSONObject env=new JSONObject();
  try{
   PackageInfo pi=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
   ApplicationInfo ai=c.getApplicationInfo();
   DisplayMetrics dm=c.getResources().getDisplayMetrics();
   ActivityManager am=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
   ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();if(am!=null)am.getMemoryInfo(mem);
   env.put("app_version_name",pi.versionName);
   env.put("app_version_code",androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pi));
   env.put("package_id",c.getPackageName());env.put("app_target_sdk",ai.targetSdkVersion);env.put("app_min_sdk",ai.minSdkVersion);
   env.put("manufacturer",Build.MANUFACTURER);env.put("model",Build.MODEL);env.put("android_release",Build.VERSION.RELEASE);
   env.put("android_api",Build.VERSION.SDK_INT);env.put("security_patch",Build.VERSION.SECURITY_PATCH);
   env.put("cpu_arch",android.text.TextUtils.join(",",Build.SUPPORTED_ABIS));env.put("logical_cpus_available",Runtime.getRuntime().availableProcessors());
   env.put("ram_total_bytes",am==null?JSONObject.NULL:mem.totalMem);env.put("ram_available_device_bytes_at_start",am==null?JSONObject.NULL:mem.availMem);
   env.put("java_heap_limit_bytes",Runtime.getRuntime().maxMemory());env.put("low_ram_device",am!=null&&am.isLowRamDevice());
   env.put("screen_width_px",dm.widthPixels);env.put("screen_height_px",dm.heightPixels);env.put("density_dpi",dm.densityDpi);
   env.put("locale",Locale.getDefault().toLanguageTag());
   env.put("app_volume_free_bytes",c.getFilesDir().getUsableSpace());env.put("network_transport_at_start",network(c));
   PowerManager pm=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
   env.put("power_save_at_start",pm!=null&&pm.isPowerSaveMode());
  }catch(Exception ignored){}
  try{env.put("access_at_start",DiagnosticAccess.capture(c));}catch(Exception ignored){}
  return env;
 }
 public static synchronized boolean start(Context context){
  if(active())return false;
  Context c=context.getApplicationContext();File dir=logs(c);
  if(!dir.isDirectory()&&!dir.mkdirs())return false;
  if(printer==null)printer=new FilePrinter.Builder(dir.getAbsolutePath()).backupStrategy(new FileSizeBackupStrategy(4*1024*1024)).build();
  session=UUID.randomUUID().toString();started=SystemClock.elapsedRealtime();count=0;dropped=0;
  baseCpu=Process.getElapsedCpuTime();baseRx=TrafficStats.getUidRxBytes(Process.myUid());baseTx=TrafficStats.getUidTxBytes(Process.myUid());baseGc=gcCount();
  activePrefs=prefs(c);activeContext=c;
  activePrefs.edit().putString("last_id",session).putString("last_environment",environment(c).toString())
       .remove("last_access_at_stop").putLong("last_duration_ms",-1).putInt("last_event_count",-1).apply();
  lastFriendAction.clear();lastUnknownSetting=0;
  log("session.start","schema=5");
  observeSettings(c);
  sampler=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"diagnostic-sampler"));
  sampler.scheduleWithFixedDelay(()->sample(c),0,10,TimeUnit.SECONDS);
  return true;
 }
 public static synchronized void log(String event,String detail){
  if(!active()||printer==null)return;
  if(count>=LIMIT){dropped++;return;}count++;emit(session,event,detail,null);
 }
 private static void emit(String id,String event,String detail,JSONObject metrics){
  try{
   JSONObject data=new JSONObject();data.put("session",id);data.put("elapsed_ms",SystemClock.elapsedRealtime()-started);
   data.put("event",event);data.put("detail",detail==null?"":detail.substring(0,Math.min(500,detail.length())));
   if(metrics!=null)data.put("metrics",metrics);
   printer.println(LogLevel.INFO,"AudioBooksDiag",data.toString());
  }catch(Exception ignored){}
 }
 private static JSONObject counters(){
  JSONObject m=new JSONObject();
  try{
   m.put("cpu_process_ms_session",delta(Process.getElapsedCpuTime(),baseCpu));
   m.put("rx_uid_bytes_session",delta(TrafficStats.getUidRxBytes(Process.myUid()),baseRx));
   m.put("tx_uid_bytes_session",delta(TrafficStats.getUidTxBytes(Process.myUid()),baseTx));
   m.put("gc_count_session",delta(gcCount(),baseGc));
  }catch(Exception ignored){}
  return m;
 }
 public static synchronized void stop(){
  if(!active())return;
  long duration=SystemClock.elapsedRealtime()-started;
  emit(session,"SESSION_STOP","events="+count+" dropped="+dropped,counters());
  if(activePrefs!=null){SharedPreferences.Editor editor=activePrefs.edit().putLong("last_duration_ms",duration).putInt("last_event_count",count+1); if(activeContext!=null)editor.putString("last_access_at_stop",DiagnosticAccess.capture(activeContext).toString());editor.apply();}
  stopObservingSettings();
  session=null;activePrefs=null;activeContext=null;
  if(sampler!=null){sampler.shutdownNow();sampler=null;}
 }
 private static void sample(Context c){
  String id=session;if(id==null)return;
  if(SystemClock.elapsedRealtime()-started>3600000){synchronized(Diag.class){if(id.equals(session))stop();}return;}
  try{
   Runtime rt=Runtime.getRuntime(); Debug.MemoryInfo mem=new Debug.MemoryInfo();Debug.getMemoryInfo(mem);
   Intent bat=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
   PowerManager pm=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
   ActivityManager am=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
   ActivityManager.MemoryInfo deviceMem=new ActivityManager.MemoryInfo();if(am!=null)am.getMemoryInfo(deviceMem);
   int level=bat==null?-1:bat.getIntExtra(BatteryManager.EXTRA_LEVEL,-1), scale=bat==null?-1:bat.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
   int temp=bat==null?Integer.MIN_VALUE:bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
   synchronized(Diag.class){
    if(!id.equals(session))return;
    if(count>=LIMIT){dropped++;return;}
    JSONObject m=counters();
    m.put("pss_process_kib",mem.getTotalPss());m.put("java_heap_used_bytes",rt.totalMemory()-rt.freeMemory());
    m.put("native_heap_allocated_bytes",Debug.getNativeHeapAllocatedSize());
    m.put("ram_available_device_bytes",am==null?JSONObject.NULL:deviceMem.availMem);
    m.put("battery_device_pct",level<0||scale<=0?JSONObject.NULL:100.0*level/scale);
    m.put("battery_device_temp_c",temp==Integer.MIN_VALUE?JSONObject.NULL:temp/10.0);
    m.put("battery_device_status",bat==null?JSONObject.NULL:bat.getIntExtra(BatteryManager.EXTRA_STATUS,-1));
    m.put("battery_plugged_type",bat==null?JSONObject.NULL:bat.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1));
    m.put("device_interactive",pm==null?JSONObject.NULL:pm.isInteractive());
    m.put("power_save",pm==null?JSONObject.NULL:pm.isPowerSaveMode());
    if(Build.VERSION.SDK_INT>=29 && pm!=null)m.put("device_thermal_status",pm.getCurrentThermalStatus());
    m.put("network_transport",network(c));count++;emit(id,"metrics","",m);
   }
  }catch(Exception e){synchronized(Diag.class){if(id.equals(session))log("metrics.error",e.getClass().getSimpleName());}}
 }
 public static boolean hasReport(Context c){return prefs(c).contains("last_id");}
 public static File export(Context c,String description)throws IOException,InterruptedException{
  if(active())throw new IOException("Stop recording first");
  SharedPreferences prefs=prefs(c);String id=prefs.getString("last_id","");if(id.isEmpty())throw new IOException("No session");
  ArrayList<JSONObject> events=new ArrayList<>();boolean stopped=false,opened=false;
  for(int i=0;i<30;i++){
   events.clear();stopped=false;opened=false;File[] files=logs(c).listFiles(File::isFile);
   if(files!=null){
    Arrays.sort(files,Comparator.comparingLong(File::lastModified));
    for(File f:files)try(BufferedReader br=new BufferedReader(new InputStreamReader(new FileInputStream(f),"UTF-8"))){
     String line;while((line=br.readLine())!=null){int start=line.indexOf("{\"session\":");if(start<0)continue;
      try{JSONObject event=new JSONObject(line.substring(start));if(!id.equals(event.optString("session")))continue;events.add(event);
       stopped|="SESSION_STOP".equals(event.optString("event"));opened|="session.start".equals(event.optString("event"));
      }catch(Exception ignored){}
     }
    }
   }
   if(stopped)break;Thread.sleep(100);
  }
  if(events.isEmpty())throw new IOException("No events");
  events.sort(Comparator.comparingLong(e->e.optLong("elapsed_ms")));
  JSONObject env;try{env=new JSONObject(prefs.getString("last_environment","{}"));}catch(Exception e){env=new JSONObject();}
  try{String end=prefs.getString("last_access_at_stop",null);if(end!=null)env.put("access_at_stop",new JSONObject(end));}catch(Exception ignored){}
  File dir=new File(c.getCacheDir(),"diagnostic-reports");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create report folder");
  File out=new File(dir,"AudioBooks-XLog-"+id+".zip");
  int expected=prefs.getInt("last_event_count",-1);long elapsed=events.get(events.size()-1).optLong("elapsed_ms");
  boolean complete=stopped&&opened&&(expected<0||expected==events.size());
  StringBuilder summary=new StringBuilder("Диагностический отчёт AudioBooks\n");
  summary.append("Сессия: ").append(id).append("\nДлительность записи: ").append(elapsed/1000.0).append(" сек.\nЗапись завершена: ").append(stopped).append("\nПолная хронология: ").append(complete).append("\nСобытий: ").append(events.size()).append("\nОписание пользователя: ").append(description).append("\n\n");
  summary.append("Версия приложения: ").append(env.optString("app_version_name","нет данных")).append(" (").append(env.optString("app_version_code","нет данных")).append(")\n");
  summary.append("Устройство: ").append(env.optString("manufacturer","")).append(" ").append(env.optString("model","")).append("\nAndroid: ").append(env.optString("android_release","")).append(", API ").append(env.optString("android_api","")).append("\n");
  summary.append("Архитектуры CPU: ").append(env.optString("cpu_arch","")).append("; доступных ядер: ").append(env.optString("logical_cpus_available","")).append("\nRAM всего, байт: ").append(env.optString("ram_total_bytes","")).append("\n");
  summary.append("Экран: ").append(env.optString("screen_width_px","")).append("×").append(env.optString("screen_height_px","")).append(", dpi=").append(env.optString("density_dpi","")).append("\nСеть при старте: ").append(env.optString("network_transport_at_start","")).append("\n");
  DiagnosticAccess.appendSummary(summary,"Доступ и оптимизация в начале записи",env.optJSONObject("access_at_start"));
  DiagnosticAccess.appendSummary(summary,"Доступ и оптимизация в конце записи",env.optJSONObject("access_at_stop"));
  JSONObject finalCounters=null;for(JSONObject e:events)if(e.optJSONObject("metrics")!=null)finalCounters=e.optJSONObject("metrics");
  if(finalCounters!=null)summary.append("\nПоследние доступные счётчики:\n").append(finalCounters).append("\n");
  summary.append("\nCPU — время процесса за сессию, сеть — байты UID за сессию, RAM PSS — снимок процесса. Батарея и доступная RAM относятся к устройству. null означает недоступные данные; точный расход батареи приложения не измеряется. URL, токены, уникальные ID устройства, IP, SSID, названия книг и переписка не собираются. Подробности устройства в environment.json.\n");
  try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(out))){
   zip.putNextEntry(new ZipEntry("summary.txt"));zip.write(summary.toString().getBytes("UTF-8"));zip.closeEntry();
   zip.putNextEntry(new ZipEntry("environment.json"));zip.write(env.toString().getBytes("UTF-8"));zip.closeEntry();
   zip.putNextEntry(new ZipEntry("events.jsonl"));for(JSONObject e:events)zip.write((e.toString()+"\n").getBytes("UTF-8"));zip.closeEntry();
  }
  return out;
 }
}
