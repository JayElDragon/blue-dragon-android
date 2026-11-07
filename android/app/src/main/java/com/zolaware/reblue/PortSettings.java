package com.zolaware.reblue;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Launch-time performance policy and independent touch-overlay preferences. */
final class PortSettings {
  static SharedPreferences prefs(Context c){return c.getSharedPreferences(VirtualControllerLayout.PREFS,Context.MODE_PRIVATE);}
  static int selectedFps(Context c){
    SharedPreferences p=prefs(c);String choice=p.getString("fps_choice","profile");
    if("30".equals(choice)||"60".equals(choice)||"120".equals(choice))return Integer.parseInt(choice);
    String profile=p.getString("performance_profile","quiet");
    return "original".equals(profile)?0:"smooth120".equals(profile)?120:"smooth".equals(profile)?60:30;
  }
  static boolean hasController(Context c){
    InputManager manager=(InputManager)c.getSystemService(Context.INPUT_SERVICE);
    if(manager==null)return false;
    for(int id:manager.getInputDeviceIds()){
      InputDevice device=manager.getInputDevice(id);
      if(device==null||device.isVirtual()||id==VirtualControllerLayout.VIRTUAL_DEVICE_ID)continue;
      int sources=device.getSources();
      if((sources&InputDevice.SOURCE_GAMEPAD)==InputDevice.SOURCE_GAMEPAD ||
          (sources&InputDevice.SOURCE_JOYSTICK)==InputDevice.SOURCE_JOYSTICK)return true;
    }
    return false;
  }
  static LinearLayout controls(Context c){
    SharedPreferences p=prefs(c);LinearLayout box=PortUi.column(c);
    addToggle(box,"Touch controls","Show the on-screen gamepad.","show_virtual_controller",true);
    addToggle(box,"Hide touch controls with a controller","Automatically hide and disable the on-screen gamepad when a controller is connected. Turn this off to keep touch controls visible, including after editing the layout.","hide_touch_with_controller",true);
    addToggle(box,"Animated menu","Subtle motion on the launch screen. Stops during gameplay and battery saver.","animate_menu",true);
    addToggle(box,"Performance overlay","FPS, app memory and GPU. Off keeps the game view clear.","show_hud",false);
    TextView label=PortUi.text(c,"Touch opacity",14,PortUi.MUTED);box.addView(label);
    SeekBar opacity=new SeekBar(c);opacity.setMax(85);opacity.setProgress(p.getInt("controller_opacity",60)-15);
    opacity.setContentDescription("Touch control opacity");opacity.setProgressTintList(android.content.res.ColorStateList.valueOf(PortUi.ACCENT));
    opacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
      public void onProgressChanged(SeekBar s,int value,boolean user){if(user)p.edit().putInt("controller_opacity",value+15).apply();}
      public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){}
    });box.addView(opacity);return box;
  }
  static void addToggle(LinearLayout parent,String title,String description,String key,boolean fallback){
    Context c=parent.getContext();SharedPreferences p=prefs(c);Switch sw=new Switch(c);
    sw.setText(title);sw.setTextColor(PortUi.TEXT);sw.setTextSize(16);sw.setMinHeight(PortUi.dp(c,48));sw.setChecked(p.getBoolean(key,fallback));
    sw.setOnCheckedChangeListener((button,checked)->p.edit().putBoolean(key,checked).apply());parent.addView(sw);
    TextView info=PortUi.text(c,description,13,PortUi.MUTED);info.setPadding(0,0,0,PortUi.dp(c,12));parent.addView(info);
  }
  // Saved ids stay as they were so existing installs keep their choice; only
  // the names shown change.
  static final String[] PROFILE_IDS={"quiet","low_power","balanced","smooth","smooth120","original"};
  static final String[] PROFILE_LABELS={"Battery saver · 30 FPS","Low-end device · 30 FPS","Quality · 30 FPS","Smooth · 60 FPS","Ultra smooth · 120 FPS","Original game settings"};
  static String profileLabel(String id){
    for(int i=0;i<PROFILE_IDS.length;i++)if(PROFILE_IDS[i].equals(id))return PROFILE_LABELS[i];
    return PROFILE_LABELS[0];
  }
  static LinearLayout performance(Context c){return performance(c,null);}
  static LinearLayout performance(Context c,java.util.function.IntConsumer applyFps){
    SharedPreferences p=prefs(c);LinearLayout box=PortUi.column(c);RadioGroup group=new RadioGroup(c);
    String[] ids=PROFILE_IDS;
    String[] labels=PROFILE_LABELS;
    String[] details={"Lower anti-aliasing, reflections and shadows. Lowest GPU load, heat and battery use.","For entry-level devices: MSAA off, smaller shadows. System Vulkan is recommended. Keeps your resolution. Compatibility is not yet verified on Mali / MediaTek.","Best image quality at the game's original 30 FPS: more anti-aliasing and larger shadows.","Game runs at its native 30 Hz; extra frames are interpolated in sync with a 60 Hz display for smooth camera and character motion. MSAA off and smaller shadows reduce load.","Same smooth interpolation, synced to a 120 Hz display. Smaller shadows; needs a 120 Hz screen and GPU headroom. Drops to 60 automatically when hot.","For comparison. Keeps the game's saved graphics and FPS settings."};
    String selected=p.getString("performance_profile","quiet");
    for(int i=0;i<ids.length;i++){
      RadioButton radio=new RadioButton(c);radio.setId(android.view.View.generateViewId());radio.setTag(ids[i]);
      radio.setText(labels[i]+"\n"+details[i]);radio.setTextSize(14);radio.setTextColor(PortUi.TEXT);radio.setPadding(0,PortUi.dp(c,10),0,PortUi.dp(c,10));
      group.addView(radio);if(ids[i].equals(selected))group.check(radio.getId());
    }
    group.setOnCheckedChangeListener((g,id)->{RadioButton chosen=g.findViewById(id);if(chosen!=null){String profile=(String)chosen.getTag();SharedPreferences.Editor change=p.edit().putString("performance_profile",profile);if(!"original".equals(profile)){int target="smooth120".equals(profile)?120:"smooth".equals(profile)?60:30;change.putString("fps_choice",Integer.toString(target)).apply();if(applyFps!=null)applyFps.accept(target);}else change.putString("fps_choice","profile").apply();}});
    box.addView(group);box.addView(PortUi.text(c,"Frame-rate changes apply immediately. Graphics quality applies at the next launch. Cinematics keep their original timing.",13,PortUi.MUTED));return box;
  }
  static String[] launchArguments(Context c){
    String profile=prefs(c).getString("performance_profile","quiet");
    if("original".equals(profile))return new String[0];
    boolean low="low_power".equals(profile);boolean balanced="balanced".equals(profile);boolean high="smooth".equals(profile)||"smooth120".equals(profile);int cap="smooth120".equals(profile)?120:"smooth".equals(profile)?60:30;
    return new String[]{"--bd_fps_limit="+cap,"--bd_supersampling=1","--bd_msaa="+(balanced?2:0),
        "--bd_anisotropy="+(balanced?4:2),"--bd_shadow_dimension="+(low||high?512:balanced?2048:1024),
        "--bd_shadow_distance=1","--bd_reflection_upscale=1","--bd_vsync=true","--log_level=info"};
  }
  static void showQuickSettings(Context c){
    LinearLayout content=PortUi.card(c);PortUi.heading(content,"Quick settings",hasController(c)?"Controller connected":"Touch input");
    content.addView(controls(c));content.addView(PortUi.text(c,"Performance and driver changes are available on the launch screen.",13,PortUi.MUTED));
    android.widget.ScrollView scroll=new android.widget.ScrollView(c);scroll.addView(content);
    AlertDialog dialog=new AlertDialog.Builder(c).setView(scroll).setPositiveButton("Back to game",null).create();
    dialog.show();GamepadNavigation.wireDialog(dialog);
  }
}
