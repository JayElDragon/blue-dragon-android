package com.zolaware.reblue;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;

/** Shared launcher/in-game options. Restart-bound controls are labelled explicitly. */
final class PortMenu {
  static final int[] BUTTONS={96,97,99,100,102,103,104,105,106,107,108,109};
  static final String[] BUTTON_NAMES={"A","B","X","Y","LB","RB","LT","RT","L3","R3","Start","Back"};
  static View tabs(Context c,boolean inGame,Runnable save,Runnable edit,IntConsumer fps,Runnable importDriver){
    LinearLayout root=PortUi.column(c);root.setPadding(PortUi.dp(c,12),PortUi.dp(c,8),PortUi.dp(c,12),0);
    String[] names=inGame?new String[]{"Save","Game","Graphics","Controls","Audio","Cheats"}:new String[]{"Game","Graphics","Controls","Audio","Cheats"};
    // Plain rows cannot acquire the vertical scroll offset that cropped the
    // old horizontal strip. Use more rows when the display or font needs them.
    int columns=Math.max(1,Math.min(names.length,(int)((c.getResources().getConfiguration().screenWidthDp-24)/(120*Math.max(1f,c.getResources().getConfiguration().fontScale)))));
    LinearLayout tabRows=PortUi.column(c);tabRows.setPadding(0,PortUi.dp(c,8),0,PortUi.dp(c,8));
    root.addView(tabRows,new LinearLayout.LayoutParams(-1,-2));
    LinearLayout row=null;
    ScrollView scroll=new ScrollView(c);scroll.setFillViewport(true);
    // The page fills the remaining window space, while tabs and Back stay visible.
    root.setLayoutParams(new android.view.ViewGroup.LayoutParams(-1,-1));
    root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
    List<Button> buttons=new ArrayList<>();
    Map<String,LinearLayout> cachedPages=new HashMap<>();
    Map<String,Integer> pageRevisions=new HashMap<>();
    final String[] activeTab={null};
    for(int index=0;index<names.length;index++){
      String name=names[index];
      if(index%columns==0){row=new LinearLayout(c);row.setGravity(android.view.Gravity.CENTER_VERTICAL);tabRows.addView(row,new LinearLayout.LayoutParams(-1,-2));}
      Button tab=PortUi.button(c,name,false);
      tab.setSingleLine(false);tab.setMaxLines(2);tab.setIncludeFontPadding(true);tab.setGravity(android.view.Gravity.CENTER);
      tab.setMinWidth(0);tab.setMinimumWidth(0);tab.setMinHeight(PortUi.dp(c,56));
      tab.setPadding(PortUi.dp(c,10),PortUi.dp(c,12),PortUi.dp(c,10),PortUi.dp(c,12));
      LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1f);
      lp.setMargins(PortUi.dp(c,3),PortUi.dp(c,4),PortUi.dp(c,3),PortUi.dp(c,4));row.addView(tab,lp);buttons.add(tab);
      tab.setOnClickListener(v->{
        if(name.equals(activeTab[0]))return;
        for(Button b:buttons)b.setTextColor(b==tab?PortUi.ACCENT:PortUi.TEXT);
        int revision=PortSettings.prefs(c).getAll().hashCode();
        LinearLayout page=cachedPages.get(name);
        if(page==null||!Integer.valueOf(revision).equals(pageRevisions.get(name))){
          page=PortUi.card(c);
          if("Save".equals(name))savePage(page,save);
          if("Game".equals(name))gamePage(page);
          if("Graphics".equals(name))graphicsPage(page,fps,importDriver,inGame);
          if("Controls".equals(name))controlsPage(page,edit,inGame);
          if("Audio".equals(name))audioPage(page);
          if("Cheats".equals(name))cheatsPage(page,inGame);
          cachedPages.put(name,page);pageRevisions.put(name,revision);
        }
        scroll.removeAllViews();scroll.addView(page);scroll.scrollTo(0,0);
        activeTab[0]=name;
      });
    }
    buttons.get(inGame?0:1).performClick();return root;
  }
  static void showInGame(Context c,Runnable save,Runnable edit,IntConsumer fps){
    showSettings(c,true,save,edit,fps,null);
  }
  static AlertDialog showSettings(Context c,boolean inGame,Runnable save,Runnable edit,IntConsumer fps,Runnable importDriver){
    final AlertDialog[] holder=new AlertDialog[1];
    View tabs=tabs(c,inGame,()->{holder[0].dismiss();save.run();},()->{holder[0].dismiss();edit.run();},target->{if(fps!=null)fps.accept(target);if(holder[0]!=null)DisplayRefresh.apply(holder[0].getWindow(),DisplayRefresh.targetFor(c));},importDriver);
    holder[0]=new AlertDialog.Builder(c).setTitle("Blue Dragon Recomp settings").setPositiveButton(inGame?"Back to game":"Back",null).create();
    holder[0].setView(tabs,0,0,0,0);
    android.view.Window window=holder[0].getWindow();
    if(window!=null)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
    holder[0].show();
    if(window!=null){
      window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(PortUi.BACKGROUND));
      window.setLayout(-1,-1);
      window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
      window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
      DisplayRefresh.apply(window,DisplayRefresh.targetFor(c));
    }
    GamepadNavigation.wireDialog(holder[0]);
    return holder[0];
  }
  private static void cheatsPage(LinearLayout page,boolean inGame){
    Context c=page.getContext();
    PortUi.heading(page,"Cheats","Switch effects on or off independently. Cheats start off whenever the app is restarted.");
    page.addView(PortUi.text(c,"Load a game before using cheats. Money, items and earned EXP remain if you save the game; switching off stops further changes. Use a separate save slot.",14,PortUi.MUTED));
    if(!inGame)page.addView(PortUi.text(c,"Open Menu → Cheats inside the game to enable these switches.",15,PortUi.ACCENT));
    int mask=0;if(inGame)try{mask=MainActivity.nativeGetCheats();}catch(UnsatisfiedLinkError ignored){}
    int[] flags={1,2,4,8,16,32,64,128,256,512,1024,2048,4096,8192};
    String[] titles={"Auto-heal · HP","Full magic · MP","Maximum money","All regular items ×99","Battle EXP ×10","Refill owned items ×99","Battle SP ×10","Enemies at 1 HP","Clear common status ailments","No enemy contact encounters","Faster running ×1.35","Gold gains ×10","Attack & magic power ×3","Infinite medals"};
    String[] details={"Keeps living party members at full HP. Does not prevent scripted deaths or one-hit defeats.","Keeps party MP full while enabled.","Maintains 99,999,999 gold while enabled.","Adds the base game's equipment, consumables and enhancements. Excludes quest keys and story items; preserves existing inventory.","Multiplies positive battle EXP gains. The game still handles level-ups and stat growth.","Keeps regular items you already own at 99, without adding new items.",
      "Multiplies positive battle SP gains for shadow classes. Original rank-ups and skill learning still run.",
      "Lowers living enemies to 1 HP during combat. Attack normally to defeat them; switching off does not restore their HP.",
      "Clears sleep, dizziness, panic, paralysis, stun, poison, Kelolon and stink. Preserves petrification and knockout states.",
      "Disables the field contact detector. Scripted battle commands remain enabled. Turn off to fight enemies by contact again.",
      "Adds 75% speed to the normal constant run in all exploration areas. Normal running already avoids automatic walking and turn slowdowns without this cheat. Keeps collisions and scripted movement.",
      "Multiplies increases in your gold balance by ten. Spending stays normal. Maximum money takes priority if both are on.",
      "Triples derived attack and magic attack during battle, capped at 9,999. Restores normal values when off or outside battle. Fixed-damage abilities keep their own rules.","Maintains the original maximum of 9,999 medals while enabled. Spent medals refill; saving keeps the current balance."};
    for(int i=0;i<flags.length;i++){
      final int flag=flags[i];Switch toggle=new Switch(c);toggle.setText(titles[i]);toggle.setTextSize(17);toggle.setTextColor(PortUi.TEXT);toggle.setMinHeight(PortUi.dp(c,56));toggle.setChecked((mask&flag)!=0);toggle.setEnabled(inGame);
      toggle.setOnCheckedChangeListener((button,on)->{try{if(!MainActivity.nativeSetCheat(flag,on)){button.setChecked(false);Toast.makeText(c,"Cheat could not be enabled.",Toast.LENGTH_SHORT).show();}}catch(UnsatisfiedLinkError e){button.setChecked(false);Toast.makeText(c,"Restart the updated app to enable cheats.",Toast.LENGTH_SHORT).show();}});
      page.addView(toggle);TextView info=PortUi.text(c,details[i],14,PortUi.MUTED);info.setPadding(0,0,0,PortUi.dp(c,12));page.addView(info);
    }
  }
  private static void savePage(LinearLayout page,Runnable save){
    PortUi.heading(page,"Save & load","Use Blue Dragon's original save system. Saving depends on the current game state.");
    Button open=PortUi.button(page.getContext(),"Open Blue Dragon menu",true);open.setOnClickListener(v->save.run());page.addView(open);
    saveAnywhere(page);
    saveFiles(page);
    page.addView(PortUi.text(page.getContext(),"This uses normal game saves, not memory snapshots. Battles and cinematics may still block opening the game menu.",14,PortUi.MUTED));
  }
  private static void saveFiles(LinearLayout page){
    Context c=page.getContext();
    PortUi.heading(page,"Save files","Move saves between Android and re:Blue on PC. Import a ZIP of one profile’s saves folder, or select a single savegame.dat.");
    Button exportSave=PortUi.button(c,"Export save files",false);
    exportSave.setOnClickListener(v->SaveTransferActivity.open(c,false));page.addView(exportSave);
    Button importSave=PortUi.button(c,"Import save files",false);
    importSave.setEnabled(!(c instanceof MainActivity));
    importSave.setOnClickListener(v->SaveTransferActivity.open(c,true));page.addView(importSave);
    page.addView(PortUi.text(c,c instanceof MainActivity?"Import from Game on the launcher after closing the game. This prevents the running game from overwriting restored saves.":"Import creates a local backup before replacing matching slots. Your other slots are kept.",13,PortUi.MUTED));
  }
  private static void saveAnywhere(LinearLayout page){
    Context c=page.getContext();SharedPreferences prefs=PortSettings.prefs(c);Switch toggle=new Switch(c);
    toggle.setText("Save away from save points (experimental)");toggle.setTextColor(PortUi.TEXT);toggle.setMinHeight(PortUi.dp(c,48));toggle.setChecked(prefs.getBoolean("save_anywhere",false));
    toggle.setOnCheckedChangeListener((button,on)->{prefs.edit().putBoolean("save_anywhere",on).apply();if(c instanceof MainActivity){try{MainActivity.nativeRequestSaveAnywhere(on);}catch(UnsatisfiedLinkError e){Toast.makeText(c,"Saved for the next full-game launch.",Toast.LENGTH_SHORT).show();}}});page.addView(toggle);
    page.addView(PortUi.text(c,"Unlocks Save in the original camp menu away from save points. Use a separate slot: saves made during story transitions may cause progression problems. Full-game testing is pending.",13,PortUi.MUTED));
  }
  private static void gamePage(LinearLayout page){
    Context c=page.getContext();PortUi.heading(page,"Game language","Available languages come from your installed discs. Changes apply at the next launch.");
    if(c.getPackageName().endsWith(".preview"))page.addView(PortUi.text(c,"This preview lists the languages found on your reference discs. The full build reads the installed discs.",13,PortUi.MUTED));
    List<String> text=languages(c,"Language"),voices=languages(c,"Voice");
    select(page,"Screen orientation","screen_orientation",new String[]{"landscape","reverse","sensor"},
        new String[]{"Landscape · locked","Landscape · reversed","Landscape · rotate between both sides"},"landscape",
        value->{if(c instanceof android.app.Activity)ScreenOrientation.apply((android.app.Activity)c);});
    page.addView(PortUi.text(c,"Always horizontal, including when Android auto-rotate is off. Applies immediately.",13,PortUi.MUTED));
    saveAnywhere(page);
    saveFiles(page);
    addLanguageChoice(page,"Game text","game_text_language",text);
    addLanguageChoice(page,"Voice track","game_voice_language",voices);
    if(text.isEmpty()&&voices.isEmpty())page.addView(PortUi.text(c,"Install the game to discover its available languages.",14,PortUi.MUTED));
    PortUi.heading(page,"Credits","Unofficial port by JayElDragon. Built on BlueDroid, reblue and ReXGlue. Blue Dragon belongs to its respective rights holders.");
  }
  private static void addLanguageChoice(LinearLayout page,String title,String key,List<String> codes){
    ArrayList<String> ids=new ArrayList<>(),labels=new ArrayList<>();ids.add("auto");labels.add("Game default");
    for(String code:codes){ids.add(code);labels.add(languageName(code));}
    select(page,title,key,ids.toArray(new String[0]),labels.toArray(new String[0]),"auto",null);
  }
  static List<String> languages(Context c,String section){
    File base=c.getExternalFilesDir(null);if(base==null)base=c.getFilesDir();File root=new File(base,"BlueDragon");
    File ini=new File(root,"game/bd_boot.ini");if(!ini.isFile())ini=new File(root,"base/bd_boot.ini");if(!ini.isFile())ini=new File(root,"bd_boot.ini");
    ArrayList<String> result=new ArrayList<>();
    try(InputStream source=ini.isFile()?new FileInputStream(ini):c.getPackageName().endsWith(".preview")?c.getResources().openRawResource(R.raw.reference_languages):null){
      if(source==null)return result;
      try(BufferedReader reader=new BufferedReader(new InputStreamReader(source,java.nio.charset.StandardCharsets.UTF_8))){
      String line;boolean inside=false;
      while((line=reader.readLine())!=null){line=line.split(";",2)[0].trim();if(line.startsWith("[")){int end=line.indexOf(']');if(end<0)continue;inside=line.substring(1,end).equalsIgnoreCase(section);line=line.substring(end+1).trim();}
        if(inside&&!line.isEmpty())for(String token:line.split("\\s+")){String code=token.toLowerCase(Locale.ROOT);if(Arrays.asList("us","jp","de","fr","es","it","kr","tw","cn","po").contains(code)&&!result.contains(code))result.add(code);}
      }
    }}catch(IOException ignored){}return result;
  }
  private static String languageName(String code){switch(code){case "us":return "English";case "jp":return "Japanese";case "fr":return "French";case "de":return "German";case "es":return "Spanish";case "it":return "Italian";case "kr":return "Korean";case "tw":return "Traditional Chinese";case "cn":return "Simplified Chinese";case "po":return "Portuguese";default:return code;}}
  private static void graphicsPage(LinearLayout page,IntConsumer applyFps,Runnable importDriver,boolean inGame){
    Context c=page.getContext();PortUi.heading(page,"Graphics & performance",inGame?"FPS targets can change now. Resolution, quality and driver settings apply after restarting the game.":"Choose a target and visual quality. Higher targets can increase heat and power use.");
    page.addView(PortSettings.performance(c,applyFps));
    PortSettings.addToggle(page,"Adaptive thermal cap","Reduce 120 to 60 FPS under light thermal stress, then to 30 FPS under moderate stress. Resolution stays unchanged. Requires Android 10+ and device sensor support.","thermal_cap",true);
    Button fast=PortUi.button(c,"Set 60 FPS target",false);
    fast.setOnClickListener(v->{
      PortSettings.prefs(c).edit().putString("fps_choice","60").apply();
      if(applyFps!=null)applyFps.accept(60);
      page.removeAllViews();graphicsPage(page,applyFps,importDriver,inGame);
      Toast.makeText(c,"60 FPS target selected. Resolution and graphics settings kept.",Toast.LENGTH_LONG).show();
    });page.addView(fast);
    page.addView(PortUi.text(c,"Changing the FPS target keeps your resolution and graphics settings. Targets are not guaranteed frame rates.",13,PortUi.MUTED));
    select(page,"Frame-rate target","fps_choice",new String[]{"profile","30","60","120"},new String[]{"Use profile target","30 FPS · original","60 FPS · smooth","120 FPS · ultra smooth"},"profile",value->{if(applyFps!=null){if(!"profile".equals(value))applyFps.accept(Integer.parseInt(value));else{String profile=PortSettings.prefs(c).getString("performance_profile","quiet");if(!"original".equals(profile))applyFps.accept("smooth120".equals(profile)?120:"smooth".equals(profile)?60:30);else Toast.makeText(c,"Restart to restore the game's saved FPS setting.",Toast.LENGTH_SHORT).show();}}});
    Button fast120=PortUi.button(c,"Set 120 FPS target",false);
    fast120.setOnClickListener(v->{PortSettings.prefs(c).edit().putString("fps_choice","120").apply();if(applyFps!=null)applyFps.accept(120);page.removeAllViews();graphicsPage(page,applyFps,importDriver,inGame);Toast.makeText(c,"120 FPS target selected. Check Performance overlay for the actual frame rate.",Toast.LENGTH_LONG).show();});page.addView(fast120);
    page.addView(PortUi.text(c,"60 and 120 FPS interpolate the game's 30 Hz motion in sync with the display. 120 FPS needs a 120 Hz screen. Movies and timing-sensitive cinematics stay at 30 FPS.",13,PortUi.MUTED));
    select(page,"Render resolution","resolution",new String[]{"960x540","1280x720","1920x1080","native"},new String[]{"960 × 540 · lower load","1280 × 720","1920 × 1080","Match display"},"1280x720",null);
    select(page,"Anti-aliasing (MSAA)","msaa",new String[]{"profile","0","2","4"},new String[]{"Use profile","Off","2×","4×"},"profile",null);
    select(page,"Texture filtering","anisotropy",new String[]{"profile","1","2","4","8","16"},new String[]{"Use profile","1×","2×","4×","8×","16×"},"profile",null);
    select(page,"Shadow map","shadow_size",new String[]{"profile","512","1024","2048","4096"},new String[]{"Use profile","512","1024","2048","4096"},"profile",null);
    PortSettings.addToggle(page,"Record performance diagnostics","Records frame times at the next game launch to diagnose stutters. Off for normal play. Does not change FPS, resolution or graphics.","capture_performance",false);
    PortUi.heading(page,"Graphics driver","Use System Vulkan for Mali / MediaTek. Turnip requires a compatible Adreno GPU. Device support is still being tested.");page.addView(DriverManager.createSettings(c,importDriver));
  }
  private static void controlsPage(LinearLayout page,Runnable edit,boolean inGame){
    Context c=page.getContext();PortUi.heading(page,"Controls","Touch visibility and button mappings apply immediately.");page.addView(PortSettings.controls(c));
    Button layout=PortUi.button(c,inGame?"Edit touch layout":"Edit layout during gameplay",false);layout.setEnabled(inGame&&edit!=null);if(edit!=null)layout.setOnClickListener(v->edit.run());page.addView(layout);
    Button reset=PortUi.button(c,"Reset touch layout",false);reset.setOnClickListener(v->{SharedPreferences p=PortSettings.prefs(c);SharedPreferences.Editor e=p.edit();for(String key:p.getAll().keySet())if(key.startsWith("touch_pos_"))e.remove(key);e.putLong("touch_layout_revision",System.nanoTime()).apply();Toast.makeText(c,"Touch layout reset",Toast.LENGTH_SHORT).show();});page.addView(reset);
    PortUi.heading(page,"Controller button mapping","Analog sticks and D-pad keep their standard directions.");
    String[] ids=new String[BUTTONS.length];for(int i=0;i<ids.length;i++)ids[i]=Integer.toString(BUTTONS[i]);
    for(int i=0;i<BUTTONS.length;i++)select(page,BUTTON_NAMES[i]+" button","map_button_"+BUTTONS[i],ids,BUTTON_NAMES,ids[i],null);
  }
  private static void audioPage(LinearLayout page){
    PortUi.heading(page,"Audio","Volume changes apply at the next game launch. Effects and voices share the game's sound bus.");
    String[] ids={"0","25","50","75","100"};
    String[] labels={"Muted","25%","50%","75%","100%"};
    select(page,"Master volume","audio_master",ids,labels,"100",null);
    select(page,"Music volume","audio_music",ids,labels,"100",null);
    select(page,"Effects & voices","audio_effects",ids,labels,"100",null);
  }
  private interface Changed{void value(String value);}
  private static void select(LinearLayout page,String title,String key,String[] ids,String[] labels,String fallback,Changed changed){
    Context c=page.getContext();SharedPreferences prefs=PortSettings.prefs(c);TextView label=PortUi.text(c,title,15,PortUi.MUTED);label.setPadding(0,PortUi.dp(c,12),0,PortUi.dp(c,4));page.addView(label);
    Spinner spinner=new Spinner(c);spinner.setContentDescription(title);spinner.setMinimumHeight(PortUi.dp(c,48));
    ArrayAdapter<String> adapter=new ArrayAdapter<String>(c,android.R.layout.simple_spinner_dropdown_item,labels){
      private View fit(View view){if(view instanceof TextView){TextView text=(TextView)view;
        text.setSingleLine(false);text.setMaxLines(Integer.MAX_VALUE);text.setIncludeFontPadding(true);
        text.setTextSize(14);text.setPadding(PortUi.dp(c,12),PortUi.dp(c,8),PortUi.dp(c,12),PortUi.dp(c,8));
        text.setMinHeight(PortUi.dp(c,48));}return view;}
      @Override public View getView(int position,View recycled,android.view.ViewGroup parent){return fit(super.getView(position,recycled,parent));}
      @Override public View getDropDownView(int position,View recycled,android.view.ViewGroup parent){return fit(super.getDropDownView(position,recycled,parent));}
    };spinner.setAdapter(adapter);
    String current=prefs.getString(key,fallback);int initial=Arrays.asList(ids).indexOf(current);if(initial<0)initial=0;spinner.setSelection(initial,false);page.addView(spinner,new LinearLayout.LayoutParams(-1,-2));
    spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> parent){}public void onItemSelected(AdapterView<?> parent,View view,int position,long id){String value=ids[position];if(!value.equals(prefs.getString(key,fallback))){prefs.edit().putString(key,value).apply();if(changed!=null)changed.value(value);}}});
  }
  static String[] launchArguments(Context c){
    LinkedHashMap<String,String> args=new LinkedHashMap<>();
    for(String arg:PortSettings.launchArguments(c)){int eq=arg.indexOf('=');if(eq>0)args.put(arg.substring(0,eq),arg.substring(eq+1));}
    SharedPreferences p=PortSettings.prefs(c);String fps=p.getString("fps_choice","profile");if(Arrays.asList("30","60","120").contains(fps))args.put("--bd_fps_limit",fps);
    String resolution=p.getString("resolution","1280x720");
    if("original".equals(p.getString("performance_profile","quiet"))&&!p.contains("resolution"))resolution="";
    if("native".equals(resolution)){args.put("--window_width","0");args.put("--window_height","0");}
    else{String[] pair=resolution.split("x");if(pair.length==2&&Arrays.asList("960x540","1280x720","1920x1080").contains(resolution)){args.put("--window_width",pair[0]);args.put("--window_height",pair[1]);}}
    for(String[] option:new String[][]{{"msaa","--bd_msaa"},{"anisotropy","--bd_anisotropy"},{"shadow_size","--bd_shadow_dimension"}}){String value=p.getString(option[0],"profile");if(!"profile".equals(value))args.put(option[1],value);}
    for(String[] volume:new String[][]{{"audio_master","--bd_audio_gain"},{"audio_music","--bd_opt_music_volume"},{"audio_effects","--bd_opt_se_volume"}}){
      if(p.contains(volume[0])){String value=p.getString(volume[0],"100");if(Arrays.asList("0","25","50","75","100").contains(value)){double percent=Integer.parseInt(value)/100.0;args.put(volume[1],Double.toString(volume[0].equals("audio_master")?percent:percent*2.0-1.0));}}
    }
    // Explicit launch overrides also clear older saved blur settings.
    args.put("--bd_dof_strength","0");
    args.put("--bd_ntsc_filter","false");
    args.put("--fullscreen","true");
    args.put("--bd_aspect_ratio","5");
    args.put("--bd_perf_csv",Boolean.toString(p.getBoolean("capture_performance",false)));
    args.put("--bd_save_anywhere",Boolean.toString(p.getBoolean("save_anywhere",false)));
    String language=p.getString("game_text_language","auto");if(languages(c,"Language").contains(language))args.put("--bd_language",language);
    String voice=p.getString("game_voice_language","auto");int voiceIndex=languages(c,"Voice").indexOf(voice);if(voiceIndex>=0)args.put("--bd_opt_voice_type",Integer.toString(voiceIndex+1));
    ArrayList<String> result=new ArrayList<>();for(Map.Entry<String,String> e:args.entrySet())result.add(e.getKey()+"="+e.getValue());return result.toArray(new String[0]);
  }
}
