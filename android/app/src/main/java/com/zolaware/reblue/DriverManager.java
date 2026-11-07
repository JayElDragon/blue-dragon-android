package com.zolaware.reblue;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports app-private ARM64 driver packages. Does not modify the system driver. */
final class DriverManager {
  private static final long MAX_BYTES=128L*1024*1024;
  static void recoverInterruptedLaunch(Context c){
    SharedPreferences p=PortSettings.prefs(c);
    if(p.getBoolean("driver_launch_pending",false)){
      p.edit().putString("graphics_driver","system").putBoolean("driver_launch_pending",false).apply();
      Toast.makeText(c,"The previous custom-driver launch did not finish. System driver restored.",Toast.LENGTH_LONG).show();
    }
  }
  static LinearLayout createSettings(Context c,Runnable importAction){
    SharedPreferences p=PortSettings.prefs(c);LinearLayout box=PortUi.column(c);
    RadioGroup choices=new RadioGroup(c);RadioButton system=new RadioButton(c),custom=new RadioButton(c);
    system.setId(android.view.View.generateViewId());custom.setId(android.view.View.generateViewId());
    system.setText("System Vulkan driver (recommended)");custom.setText("Imported driver / Turnip (experimental)");
    system.setTextColor(PortUi.TEXT);custom.setTextColor(PortUi.TEXT);
    boolean available=new File(p.getString("driver_directory",""),p.getString("driver_library","missing")).isFile()&&Build.VERSION.SDK_INT>=28;
    custom.setEnabled(available);choices.addView(system);choices.addView(custom);
    choices.check(available&&"custom".equals(p.getString("graphics_driver","system"))?custom.getId():system.getId());
    choices.setOnCheckedChangeListener((g,id)->p.edit().putString("graphics_driver",id==custom.getId()?"custom":"system").apply());box.addView(choices);
    TextView info=PortUi.text(c,available?p.getString("driver_name","Imported driver"):"No driver imported. Turnip requires a compatible Adreno GPU and driver build.",13,PortUi.MUTED);box.addView(info);
    box.addView(PortUi.text(c,"Mali / MediaTek: use the system Vulkan driver. Turnip does not support Mali. A 64-bit device and compatible Vulkan features are required; compatibility has not been validated on every GPU.",13,PortUi.MUTED));
    Button importButton=PortUi.button(c,"Import driver ZIP",false);if(importAction!=null)importButton.setOnClickListener(v->importAction.run());else{importButton.setText("Manage drivers on the launch screen");importButton.setEnabled(false);}box.addView(importButton);
    box.addView(PortUi.text(c,"Your system driver stays installed. If a custom-driver launch fails, reopen Blue Dragon Recomp to recover with the system driver.",13,PortUi.MUTED));return box;
  }
  static void prepareEnvironment(Context c){
    SharedPreferences p=PortSettings.prefs(c);boolean custom="custom".equals(p.getString("graphics_driver","system"));
    try {
      android.system.Os.setenv("BLUEDROID_DRIVER_DIR",custom?p.getString("driver_directory",""):"",true);
      android.system.Os.setenv("BLUEDROID_DRIVER_LIBRARY",custom?p.getString("driver_library",""):"",true);
      android.system.Os.setenv("BLUEDROID_DRIVER_HOOK_DIR",c.getApplicationInfo().nativeLibraryDir,true);
      File temp=new File(c.getCacheDir(),"driver-temp");if(!temp.isDirectory()&&!temp.mkdirs())throw new IOException("Cannot create driver cache");
      android.system.Os.setenv("BLUEDROID_DRIVER_TEMP_DIR",temp.getAbsolutePath(),true);
      // Must reach disk before native startup; cleared after the game reports a GPU.
      if(custom&&!p.edit().putBoolean("driver_launch_pending",true).commit())throw new IOException("Cannot store driver recovery state");
    } catch(Exception e){throw new IllegalStateException("Could not prepare Vulkan driver",e);}
  }
  static void confirmLaunch(Context c){SharedPreferences p=PortSettings.prefs(c);if(p.getBoolean("driver_launch_pending",false))p.edit().putBoolean("driver_launch_pending",false).apply();}
  static String importZip(Context c,Uri uri) throws Exception {
    if(Build.VERSION.SDK_INT<28)throw new IOException("Custom drivers require Android 9 or newer.");
    File parent=new File(c.getFilesDir(),"gpu-drivers");if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Cannot create private driver folder");
    File staging=new File(parent,UUID.randomUUID().toString());if(!staging.mkdir())throw new IOException("Cannot create driver folder");
    boolean installed=false;
    try {
      String prefix=staging.getCanonicalPath()+File.separator;long bytes=0;int count=0;
      InputStream source=c.getContentResolver().openInputStream(uri);if(source==null)throw new IOException("Cannot open ZIP");
      try(ZipInputStream zip=new ZipInputStream(new BufferedInputStream(source))){
        ZipEntry entry;byte[] buffer=new byte[32768];
        while((entry=zip.getNextEntry())!=null){
          if(++count>256)throw new IOException("Too many ZIP entries");
          String name=entry.getName();if(name.contains("\\")||name.startsWith("/"))throw new IOException("Invalid driver path");
          File dest=new File(staging,name);if(!dest.getCanonicalPath().startsWith(prefix))throw new IOException("Invalid driver path");
          if(entry.isDirectory()){if(!dest.isDirectory()&&!dest.mkdirs())throw new IOException("Cannot create driver directory");continue;}
          if(dest.exists())throw new IOException("Duplicate ZIP entry");
          if(!dest.getParentFile().isDirectory()&&!dest.getParentFile().mkdirs())throw new IOException("Cannot create directory");
          try(FileOutputStream out=new FileOutputStream(dest)){int n;while((n=zip.read(buffer))!=-1){bytes+=n;if(bytes>MAX_BYTES)throw new IOException("Driver ZIP exceeds 128 MiB");out.write(buffer,0,n);}}
        }
      }
      File meta=new File(staging,"meta.json");if(!meta.isFile())meta=new File(staging,"driver.json");
      if(!meta.isFile()||meta.length()>65536)throw new IOException("Missing or invalid driver metadata");
      byte[] metadata=new byte[(int)meta.length()];try(DataInputStream in=new DataInputStream(new FileInputStream(meta))){in.readFully(metadata);}
      JSONObject json=new JSONObject(new String(metadata,StandardCharsets.UTF_8));
      if(json.optInt("minApi",28)>Build.VERSION.SDK_INT)throw new IOException("Driver requires a newer Android version");
      String library=json.getString("libraryName");
      if(!library.matches("[A-Za-z0-9_.-]+\\.so"))throw new IOException("Invalid driver library name");
      File lib=new File(staging,library);if(!lib.isFile())throw new IOException("Driver library not found");
      verifyArm64(lib);
      String name=json.optString("name","Custom Vulkan driver");String author=json.optString("author","");
      if(!author.isEmpty())name+=" · "+author;
      if(!PortSettings.prefs(c).edit().putString("driver_directory",staging.getAbsolutePath()).putString("driver_library",library).putString("driver_name",name).putString("graphics_driver","system").commit())throw new IOException("Cannot store driver selection");
      installed=true;return name;
    }finally{if(!installed)deleteStaging(staging,staging.getCanonicalPath());}
  }
  private static void verifyArm64(File f) throws IOException {
    byte[] h=new byte[20];try(DataInputStream in=new DataInputStream(new FileInputStream(f))){in.readFully(h);}
    if(h[0]!=127||h[1]!='E'||h[2]!='L'||h[3]!='F'||h[4]!=2||h[5]!=1||(h[16]&255)!=3||h[17]!=0||(h[18]&255)!=183||h[19]!=0)throw new IOException("The driver must be an ARM64 ELF shared library");
  }
  private static void deleteStaging(File f,String root) throws IOException {
    String path=f.getCanonicalPath();if(!path.equals(root)&&!path.startsWith(root+File.separator))throw new IOException("Invalid cleanup path");
    File[] files=f.listFiles();if(files!=null)for(File child:files)deleteStaging(child,root);if(f.exists()&&!f.delete())android.util.Log.w("BlueDroid","Could not clean incomplete driver import");
  }
}
