package com.zolaware.reblue;

import android.annotation.SuppressLint;

import android.app.ActivityManager;

import android.content.Context;

import android.content.SharedPreferences;

import android.os.Handler;

import android.os.Looper;

import android.util.Log;

import android.view.KeyEvent;

import android.view.LayoutInflater;

import android.view.MotionEvent;

import android.view.View;

import android.widget.RelativeLayout;

import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import org.libsdl.app.BlueDroidControllerBridge;

import java.util.Locale;

/**

 * Virtual on-screen gamepad + HUD overlay, drawn directly over the game's

 * Vulkan surface. Modeled on Blue Dragon's original Xbox 360 controller

 * layout (A/B/X/Y diamond, LB/LT/RB/RT, both analog sticks, D-pad,

 * START/BACK) and on how WINDROID-EMU's Dante's Inferno Android port wires

 * a virtual pad into SDL3 -- same underlying SDK, same

 * SDLControllerManager plumbing, adapted here for re:Blue/BlueDroid.

 *

 * The HUD (added in v48) polls the engine's already-existing frame-stats

 * counter (bd::gpu::GetFrameStats(), exposed via nativeGetFps()) and the

 * Vulkan device name the engine already resolves at boot

 * (bd::gpu::Video::GetDeviceName(), exposed via nativeGetGpuName()) --

 * RAM usage needs no native code at all, since ActivityManager.MemoryInfo

 * already gives the whole device's used/total memory from Java.

 */

public class VirtualControllerLayout extends RelativeLayout implements android.hardware.input.InputManager.InputDeviceListener, SharedPreferences.OnSharedPreferenceChangeListener {

  private static final String TAG = "VirtualControllerLayout";

  public static final int VIRTUAL_DEVICE_ID = 9999;

  public static final String PREFS = "reblue_settings";

  private static boolean joystickRegistered = false;

  private VirtualJoystickView stickLeft;

  private VirtualJoystickView stickRight;

  private VirtualDpadView dpad;

  private View btnA, btnB, btnX, btnY;

  private View btnLb, btnLt, btnRb, btnRt;

  private View btnStart, btnSelect, btnL3, btnR3;

  private android.widget.Button menuButton;
  private boolean editingLayout=false;
  private boolean thermalLimited=false,thermalSynced=false;
  private long lastThermalStress=0;
  private View dragTarget;
  private float dragX,dragY,dragStartX,dragStartY;
  private final int[] movableIds={R.id.layout_left_bumpers,R.id.layout_right_bumpers,R.id.stick_left,R.id.dpad,R.id.layout_center_buttons,R.id.stick_right,R.id.layout_action_buttons};
  private final Runnable hideMenu=()->{if(menuButton!=null&&this.gameRunning&&!editingLayout)menuButton.setVisibility(GONE);};
  private View hudContainer;

  private TextView tvHudStats;

  private final Handler hudHandler = new Handler(Looper.getMainLooper());

  private Runnable hudTick;

  // v53: the gamepad is only shown during gameplay (see pollGamePhase()).

  private boolean gamepadPref = true;

  private boolean hideWithController = true;

  private boolean controllerConnected = false;

  private boolean showStats = false;

  private boolean sessionActive = true;

  private boolean attached = false;

  private long lastMemorySample = 0;

  private float appMemoryMiB = 0;

  private float batteryTemperatureC = Float.NaN;
  private int deviceThermalStatus = -1;

  private String cachedGpuName = "";

  private android.hardware.input.InputManager inputManager;

  private boolean gameRunning = false;

  private static final long HUD_UPDATE_INTERVAL_MS = 1000;

  public VirtualControllerLayout(Context context) {

    super(context);

    init();

  }

  private void init() {

    setFocusable(false);

    setFocusableInTouchMode(false);

    LayoutInflater.from(getContext()).inflate(R.layout.layout_virtual_controller, this, true);

    SharedPreferences prefs = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);

    int opacity = prefs.getInt("controller_opacity", 70);

    float alpha = Math.max(0.15f, Math.min(1.0f, opacity / 100f));

    View controlsContainer = findViewById(R.id.layout_controls_container);

    if (controlsContainer != null) {

      controlsContainer.setAlpha(alpha);

      controlsContainer.setVisibility(GONE); // hidden until the game is running

    }

    gamepadPref = prefs.getBoolean("show_virtual_controller", true);

    registerVirtualGamepad();

    bindViews();

    setupListeners();

    setupHud();

    android.widget.Button menu = PortUi.button(getContext(), "Menu", false);
    menuButton=menu;
    android.graphics.drawable.GradientDrawable menuBg=PortUi.background(getContext(),0x80132338,16);menuBg.setStroke(PortUi.dp(getContext(),1),0x809EB0C8);menu.setBackground(menuBg);menu.setTextColor(0xE6EDF5FF);menu.setVisibility(GONE);

    menu.setContentDescription("Open quick settings");

    RelativeLayout.LayoutParams menuLp = new RelativeLayout.LayoutParams(PortUi.dp(getContext(),92),PortUi.dp(getContext(),48));

    menuLp.addRule(RelativeLayout.ALIGN_PARENT_TOP);menuLp.addRule(RelativeLayout.CENTER_HORIZONTAL);

    menuLp.topMargin=PortUi.dp(getContext(),8);menu.setLayoutParams(menuLp);

    menu.setOnClickListener(v -> {
      if(editingLayout){editingLayout=false;menuButton.setText("Menu");updateControlVisibility();revealMenu();}
      else openPortMenu();
    });

    addView(menu);

  }

  /**

   * Registers a virtual controller with SDL3's joystick subsystem, reported

   * to the game with the vendor/product IDs of a wired Xbox 360 controller

   * (0x045E/0x028E) -- Blue Dragon's original input mapping targets exactly

   * that pad, so identifying as one avoids any guest-side remapping.

   */

  public void registerVirtualGamepad() {

    if (joystickRegistered) return;

    try {

      BlueDroidControllerBridge.nativeAddJoystick(

          VIRTUAL_DEVICE_ID,

          "Virtual Xbox 360 Controller",

          "Virtual Gamepad",

          0x045E, // Microsoft

          0x028E, // Xbox 360 Controller

          0xFFFF, // Button mask

          6,      // 6 axes (LX, LY, RX, RY, LT, RT)

          0x3F,   // Axis mask

          1,      // 1 Hat (D-Pad)

          false,

          false

      );

      joystickRegistered = true;

      Log.i(TAG, "Virtual Xbox 360 gamepad registered in SDL3 (deviceId " + VIRTUAL_DEVICE_ID + ")");

    } catch (Throwable t) {

      Log.w(TAG, "Could not call nativeAddJoystick: " + t.getMessage());

    }

  }

  private void bindViews() {

    stickLeft = findViewById(R.id.stick_left);

    stickRight = findViewById(R.id.stick_right);

    dpad = findViewById(R.id.dpad);

    btnA = findViewById(R.id.btn_a);

    btnB = findViewById(R.id.btn_b);

    btnX = findViewById(R.id.btn_x);

    btnY = findViewById(R.id.btn_y);

    btnLt = findViewById(R.id.btn_lt);

    btnLb = findViewById(R.id.btn_lb);

    btnRt = findViewById(R.id.btn_rt);

    btnRb = findViewById(R.id.btn_rb);

    btnSelect = findViewById(R.id.btn_select);

    btnStart = findViewById(R.id.btn_start);

    btnL3 = findViewById(R.id.btn_l3);

    btnR3 = findViewById(R.id.btn_r3);

    hudContainer = findViewById(R.id.hud_container);

    tvHudStats = findViewById(R.id.tv_hud_stats);

  }

  private void setupListeners() {

    if (stickLeft != null) {

      stickLeft.setOnJoystickMoveListener((x, y) -> {

        dispatchAnalog(0, x); // Left X

        dispatchAnalog(1, y); // Left Y

      });

    }

    if (stickRight != null) {

      stickRight.setOnJoystickMoveListener((x, y) -> {

        dispatchAnalog(2, x); // Right X

        dispatchAnalog(3, y); // Right Y

      });

    }

    if (dpad != null) {

      dpad.setOnDpadListener((up, down, left, right, hatX, hatY) -> {

        try {

          BlueDroidControllerBridge.onNativeHat(VIRTUAL_DEVICE_ID, 0, hatX, hatY);

        } catch (Throwable ignored) {}

        dispatchKey(KeyEvent.KEYCODE_DPAD_UP, up);

        dispatchKey(KeyEvent.KEYCODE_DPAD_DOWN, down);

        dispatchKey(KeyEvent.KEYCODE_DPAD_LEFT, left);

        dispatchKey(KeyEvent.KEYCODE_DPAD_RIGHT, right);

      });

    }

    bindButtonTouch(btnA, KeyEvent.KEYCODE_BUTTON_A);

    bindButtonTouch(btnB, KeyEvent.KEYCODE_BUTTON_B);

    bindButtonTouch(btnX, KeyEvent.KEYCODE_BUTTON_X);

    bindButtonTouch(btnY, KeyEvent.KEYCODE_BUTTON_Y);

    bindButtonTouch(btnLb, KeyEvent.KEYCODE_BUTTON_L1);

    bindButtonTouch(btnRb, KeyEvent.KEYCODE_BUTTON_R1);

    bindTriggerTouch(btnLt, KeyEvent.KEYCODE_BUTTON_L2, 4);

    bindTriggerTouch(btnRt, KeyEvent.KEYCODE_BUTTON_R2, 5);

    bindButtonTouch(btnSelect, KeyEvent.KEYCODE_BUTTON_SELECT);

    bindButtonTouch(btnStart, KeyEvent.KEYCODE_BUTTON_START);

    bindButtonTouch(btnL3, KeyEvent.KEYCODE_BUTTON_THUMBL);

    bindButtonTouch(btnR3, KeyEvent.KEYCODE_BUTTON_THUMBR);

  }

  @SuppressLint("ClickableViewAccessibility")

  private void bindButtonTouch(View view, int keyCode) {

    if (view == null) return;

    view.setOnTouchListener((v, event) -> {

      switch (event.getActionMasked()) {

        case MotionEvent.ACTION_DOWN:

          v.setPressed(true);

          dispatchButton(keyCode, true);

          return true;

        case MotionEvent.ACTION_UP:

        case MotionEvent.ACTION_CANCEL:

          v.setPressed(false);

          dispatchButton(keyCode, false);

          return true;

      }

      return false;

    });

  }

  @SuppressLint("ClickableViewAccessibility")

  private void bindTriggerTouch(View view, int keyCode, int axis) {

    if (view == null) return;

    view.setOnTouchListener((v, event) -> {

      switch (event.getActionMasked()) {

        case MotionEvent.ACTION_DOWN:

          v.setPressed(true);

          dispatchButton(keyCode, true);

          dispatchAnalog(axis, 1.0f);

          return true;

        case MotionEvent.ACTION_UP:

        case MotionEvent.ACTION_CANCEL:

          v.setPressed(false);

          dispatchButton(keyCode, false);

          dispatchAnalog(axis, 0.0f);

          return true;

      }

      return false;

    });

  }

  private boolean cutsceneTouchStart;

  private void dispatchButton(int keyCode, boolean pressed) {
    if (keyCode == KeyEvent.KEYCODE_BUTTON_START) {
      if (!pressed && cutsceneTouchStart) {
        cutsceneTouchStart = false;
        return;
      }
      if (pressed && getContext() instanceof MainActivity &&
          ((MainActivity)getContext()).handleCutsceneStart(true)) {
        cutsceneTouchStart = true;
        return;
      }
    }

    try {

      if (pressed) {

        BlueDroidControllerBridge.onNativePadDown(VIRTUAL_DEVICE_ID, keyCode);

      } else {

        BlueDroidControllerBridge.onNativePadUp(VIRTUAL_DEVICE_ID, keyCode);

      }

    } catch (Throwable ignored) {}

    try {

      if (pressed) {

        SDLActivity.onNativeKeyDown(keyCode);

      } else {

        SDLActivity.onNativeKeyUp(keyCode);

      }

    } catch (Throwable ignored) {}

  }

  private void dispatchKey(int keyCode, boolean pressed) {

    try {

      if (pressed) {

        BlueDroidControllerBridge.onNativePadDown(VIRTUAL_DEVICE_ID, keyCode);

        SDLActivity.onNativeKeyDown(keyCode);

      } else {

        BlueDroidControllerBridge.onNativePadUp(VIRTUAL_DEVICE_ID, keyCode);

        SDLActivity.onNativeKeyUp(keyCode);

      }

    } catch (Throwable ignored) {}

  }

  private void dispatchAnalog(int axis, float value) {

    try {

      BlueDroidControllerBridge.onNativeJoy(VIRTUAL_DEVICE_ID, axis, value);

    } catch (Throwable ignored) {}

  }

  // ---- HUD: FPS, RAM used/total, GPU name --------------------------------

  private void setupHud() {

    hudTick = () -> {

      if (!attached || !sessionActive) return;

      pollGamePhase();

      updateThermalCap();
      if (showStats) updateHudText();

      hudHandler.postDelayed(hudTick, HUD_UPDATE_INTERVAL_MS);

    };

    refreshPreferences();

  }

  private void pollGamePhase() {
    if(getContext() instanceof MainActivity)((MainActivity)getContext()).syncDisplayRate(thermalLevel);
    try{android.view.Display display=getDisplay();if(display!=null)MainActivity.nativeSetDisplayRefresh(display.getRefreshRate());}catch(UnsatisfiedLinkError ignored){}

    try { gameRunning = MainActivity.nativeIsGameRunning(); } catch (Throwable ignored) { gameRunning = false; }

    if(gameRunning)DriverManager.confirmLaunch(getContext());

    updateControlVisibility();

  }

  private void refreshPreferences() {

    SharedPreferences prefs=PortSettings.prefs(getContext());

    gamepadPref=prefs.getBoolean("show_virtual_controller",true);

    hideWithController=prefs.getBoolean("hide_touch_with_controller",true);

    showStats=prefs.getBoolean("show_hud",false);

    View controls=findViewById(R.id.layout_controls_container);

    if(controls!=null)controls.setAlpha(Math.max(0.15f,Math.min(1f,prefs.getInt("controller_opacity",60)/100f)));

    if(hudContainer!=null)hudContainer.setVisibility(showStats?VISIBLE:GONE);

    updateControlVisibility();

  }

  private void updateControlVisibility() {

    View controls=findViewById(R.id.layout_controls_container);

    if(controls==null)return;

    boolean visible=sessionActive && gameRunning && (editingLayout || (gamepadPref && !(hideWithController && controllerConnected)));

    if(!visible && controls.getVisibility()==VISIBLE)releaseAllInputs();

    controls.setVisibility(visible?VISIBLE:GONE);

  }

  private void refreshController() {

    boolean previous=controllerConnected;
    controllerConnected=PortSettings.hasController(getContext());
    if(previous!=controllerConnected){
      releaseAllInputs();
      Log.i("BlueDroid","Physical controller "+(controllerConnected?"connected: applying touch visibility preference":"disconnected: gameplay touch restored"));
    }
    updateControlVisibility();

  }

  @Override public void onInputDeviceAdded(int id){refreshController();}

  @Override public void onInputDeviceRemoved(int id){refreshController();}

  @Override public void onInputDeviceChanged(int id){refreshController();}

  @Override public void onSharedPreferenceChanged(SharedPreferences p,String key){refreshPreferences();if(key==null||key.startsWith("touch_pos_")||"touch_layout_revision".equals(key))applyTouchPositions();}

  public boolean shouldDisableGameplayTouch(){return sessionActive&&gameRunning&&hideWithController&&controllerConnected&&!editingLayout;}

  public void revealMenu(){
    if(menuButton==null||!sessionActive||!gameRunning)return;
    menuButton.setVisibility(VISIBLE);hudHandler.removeCallbacks(hideMenu);
  }
  public void onControllerInput(){
    refreshController();
    if(menuButton==null)return;hudHandler.removeCallbacks(hideMenu);
    if(editingLayout){editingLayout=false;dragTarget=null;menuButton.setText("Menu");releaseAllInputs();updateControlVisibility();}
    menuButton.setVisibility(GONE);
  }
  // Graded, proactive thermal control. Level 1 (at most 60 FPS) starts at
  // THERMAL_STATUS_LIGHT or when Android forecasts the device will reach its
  // throttling point within 10 s; level 2 (30 FPS) only at MODERATE or worse.
  // A level is held for 30 s after the last trigger so the cap does not flap.
  private int thermalLevel=0;private long lastLevel1=0,lastLevel2=0;
  private void updateThermalCap(){
    if(!gameRunning)return;
    boolean enabled=PortSettings.prefs(getContext()).getBoolean("thermal_cap",true);
    int level=0;long now=android.os.SystemClock.uptimeMillis();
    if(android.os.Build.VERSION.SDK_INT>=29){
      android.os.PowerManager power=(android.os.PowerManager)getContext().getSystemService(Context.POWER_SERVICE);
      if(power!=null){int status;try{status=power.getCurrentThermalStatus();}catch(RuntimeException unavailable){return;}
        deviceThermalStatus=status;
        float headroom=Float.NaN;
        if(android.os.Build.VERSION.SDK_INT>=30){try{headroom=power.getThermalHeadroom(10);}catch(RuntimeException ignored){}}
        if(enabled){
          if(status>=android.os.PowerManager.THERMAL_STATUS_MODERATE)lastLevel2=now;
          else if(status>=android.os.PowerManager.THERMAL_STATUS_LIGHT||(!Float.isNaN(headroom)&&headroom>=0.95f))lastLevel1=now;
          if(lastLevel2>0&&now-lastLevel2<30000)level=2;
          else if(lastLevel1>0&&now-lastLevel1<30000)level=1;
        }
      }
    }
    boolean limit=level>0;
    if(level!=thermalLevel||!thermalSynced){
      int previous=thermalLevel;
      try{MainActivity.nativeSetThermalLevel(level);}
      catch(UnsatisfiedLinkError oldLibrary){try{MainActivity.nativeSetThermalLimit(level>=2);}catch(UnsatisfiedLinkError ignored){return;}}
      thermalLevel=level;thermalLimited=limit;
      if(getContext() instanceof MainActivity)((MainActivity)getContext()).syncDisplayRate(level);
      if(thermalSynced&&level!=previous)android.widget.Toast.makeText(getContext(),level==2?"Thermal protection: temporary 30 FPS cap. Resolution unchanged.":level==1?"Device warming up: FPS temporarily limited to 60.":"Thermal cap released. Your selected FPS target is restored.",android.widget.Toast.LENGTH_LONG).show();
      thermalSynced=true;
    }
  }
  public void openPortMenu(){
    releaseAllInputs();hudHandler.removeCallbacks(hideMenu);
    PortMenu.showInGame(getContext(),()->{
      hudHandler.postDelayed(()->{dispatchButton(KeyEvent.KEYCODE_BUTTON_START,true);hudHandler.postDelayed(()->dispatchButton(KeyEvent.KEYCODE_BUTTON_START,false),100);},150);
    },()->{
      releaseAllInputs();editingLayout=true;menuButton.setText("Done");menuButton.setVisibility(VISIBLE);updateControlVisibility();
      android.widget.Toast.makeText(getContext(),"Drag the controls, then select Done.",android.widget.Toast.LENGTH_LONG).show();
    },target->{try{if(!MainActivity.nativeRequestFps(target))android.widget.Toast.makeText(getContext(),"FPS target could not be queued.",android.widget.Toast.LENGTH_SHORT).show();if(getContext() instanceof MainActivity)((MainActivity)getContext()).syncDisplayRate(thermalLevel);}catch(UnsatisfiedLinkError e){android.widget.Toast.makeText(getContext(),"FPS target saved for the full game build.",android.widget.Toast.LENGTH_SHORT).show();}});
  }
  @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
    super.onLayout(changed,left,top,right,bottom);
    // Restore only after Android has measured the overlay, including a fresh
    // process or a display-size change. Never overwrite an active drag.
    applyTouchPositions();
  }
  private void applyTouchPositions(){
    SharedPreferences p=PortSettings.prefs(getContext());
    post(()->{if(!editingLayout&&getWidth()>0&&getHeight()>0)for(int id:movableIds){View v=findViewById(id);if(v!=null){String key=getResources().getResourceEntryName(id);v.setTranslationX(p.getFloat("touch_pos_x_"+key,0)*getWidth());v.setTranslationY(p.getFloat("touch_pos_y_"+key,0)*getHeight());}}});
  }
  @Override public boolean dispatchTouchEvent(MotionEvent event){
    if(!editingLayout)return super.dispatchTouchEvent(event);
    if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
      int[] location=new int[2];menuButton.getLocationOnScreen(location);
      if(event.getRawX()>=location[0]&&event.getRawX()<=location[0]+menuButton.getWidth()&&event.getRawY()>=location[1]&&event.getRawY()<=location[1]+menuButton.getHeight())return super.dispatchTouchEvent(event);
      for(int id:movableIds){View v=findViewById(id);v.getLocationOnScreen(location);if(event.getRawX()>=location[0]&&event.getRawX()<=location[0]+v.getWidth()&&event.getRawY()>=location[1]&&event.getRawY()<=location[1]+v.getHeight()){dragTarget=v;dragX=event.getRawX();dragY=event.getRawY();dragStartX=v.getTranslationX();dragStartY=v.getTranslationY();break;}}
      return true;
    }
    if(dragTarget==null)return super.dispatchTouchEvent(event);
    if(event.getActionMasked()==MotionEvent.ACTION_MOVE){
      float x=dragStartX+event.getRawX()-dragX,y=dragStartY+event.getRawY()-dragY;
      dragTarget.setTranslationX(Math.max(-dragTarget.getLeft(),Math.min(getWidth()-dragTarget.getRight(),x)));
      dragTarget.setTranslationY(Math.max(-dragTarget.getTop(),Math.min(getHeight()-dragTarget.getBottom(),y)));return true;
    }
    if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL){
      String key=getResources().getResourceEntryName(dragTarget.getId());PortSettings.prefs(getContext()).edit().putFloat("touch_pos_x_"+key,dragTarget.getTranslationX()/Math.max(1,getWidth())).putFloat("touch_pos_y_"+key,dragTarget.getTranslationY()/Math.max(1,getHeight())).apply();dragTarget=null;return true;
    }
    return true;
  }

  private void releaseAllInputs() {

    if(stickLeft!=null)stickLeft.releaseTouch();

    if(stickRight!=null)stickRight.releaseTouch();

    if(dpad!=null)dpad.releaseTouch();

    int[] keys={KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_BUTTON_X,KeyEvent.KEYCODE_BUTTON_Y,

      KeyEvent.KEYCODE_BUTTON_L1,KeyEvent.KEYCODE_BUTTON_R1,KeyEvent.KEYCODE_BUTTON_L2,KeyEvent.KEYCODE_BUTTON_R2,

      KeyEvent.KEYCODE_BUTTON_START,KeyEvent.KEYCODE_BUTTON_SELECT,KeyEvent.KEYCODE_BUTTON_THUMBL,KeyEvent.KEYCODE_BUTTON_THUMBR};

    for(int key:keys)dispatchButton(key,false);

    for(int axis=0;axis<6;axis++)dispatchAnalog(axis,0);

    View[] buttons={btnA,btnB,btnX,btnY,btnLb,btnLt,btnRb,btnRt,btnStart,btnSelect,btnL3,btnR3};

    for(View button:buttons)if(button!=null)button.setPressed(false);

  }

  public void setSessionActive(boolean active) {

    sessionActive=active;hudHandler.removeCallbacks(hudTick);

    if(!active){releaseAllInputs();hudHandler.removeCallbacks(hideMenu);editingLayout=false;dragTarget=null;}

    updateControlVisibility();

    if(active && attached){refreshController();hudHandler.post(hudTick);}

  }

  private void updateHudText() {

    if (tvHudStats == null) return;

    float fps = 0f;

    try { fps=MainActivity.nativeGetFps(); } catch(Throwable ignored) {}

    if(cachedGpuName.isEmpty() || cachedGpuName.equals("unknown")){

      try { cachedGpuName=MainActivity.nativeGetGpuName(); } catch(Throwable ignored) {}

      if(cachedGpuName==null)cachedGpuName="";

    }

    long now=android.os.SystemClock.uptimeMillis();

    if(now-lastMemorySample>=5000){

      appMemoryMiB=android.os.Debug.getPss()/1024f;

      lastMemorySample=now;

      batteryTemperatureC=Float.NaN;
      try {
        android.content.Intent battery=getContext().registerReceiver(null,
            new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        if(battery!=null&&battery.hasExtra(android.os.BatteryManager.EXTRA_TEMPERATURE)){
          int value=battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
          if(value>=-400&&value<=1000)batteryTemperatureC=value/10f;
        }
      } catch(RuntimeException unavailable) {}

    }

    String gpuName=cachedGpuName.isEmpty()?"Initializing GPU":cachedGpuName;

    String[] thermalNames={"Normal","Light","Moderate","Severe","Critical","Emergency","Shutdown"};
    String thermal=deviceThermalStatus>=0&&deviceThermalStatus<thermalNames.length?thermalNames[deviceThermalStatus]:"Unavailable";
    String temperature=Float.isNaN(batteryTemperatureC)?"Battery temp unavailable":String.format(Locale.US,"Battery %.1f °C",batteryTemperatureC);
    String text=String.format(Locale.US,"%d FPS / %.0f Hz  ·  App PSS %.0f MiB  ·  %s\n%s  ·  Thermal: %s%s",Math.round(fps),getDisplay()!=null?getDisplay().getRefreshRate():0f,appMemoryMiB,gpuName,temperature,thermal,thermalLimited?(thermalLevel>=2?" · 30 FPS thermal cap":" · 60 FPS thermal cap"):"");

    tvHudStats.setText(text);

    if (deviceThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE) {
      tvHudStats.setTextColor(0xFFE3B341);
    } else if (fps >= 29.0f) {

      tvHudStats.setTextColor(0xFF3FB950); // green

    } else if (fps >= 24.0f) {

      tvHudStats.setTextColor(0xFFE3B341); // yellow

    } else if (fps > 0f) {

      tvHudStats.setTextColor(0xFFF85149); // red

    } else {

      tvHudStats.setTextColor(0xFF8B949E); // muted gray while initializing

    }

  }

  @Override protected void onAttachedToWindow(){

    super.onAttachedToWindow();attached=true;

    inputManager=(android.hardware.input.InputManager)getContext().getSystemService(Context.INPUT_SERVICE);

    if(inputManager!=null)inputManager.registerInputDeviceListener(this,hudHandler);

    PortSettings.prefs(getContext()).registerOnSharedPreferenceChangeListener(this);

    refreshPreferences();refreshController();setSessionActive(true);

  }

  @Override protected void onDetachedFromWindow(){

    setSessionActive(false);attached=false;

    if(inputManager!=null)inputManager.unregisterInputDeviceListener(this);

    PortSettings.prefs(getContext()).unregisterOnSharedPreferenceChangeListener(this);

    super.onDetachedFromWindow();

  }

}

