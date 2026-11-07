package com.zolaware.reblue;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;

import org.libsdl.app.SDLActivity;

/**
 * Entry Activity for BlueDroid, but not the launcher (see
 * AndroidManifest.xml / SetupActivity) -- the install folder and the 3
 * discs are picked there, in a plain Activity, before this one (which
 * draws with Vulkan) ever exists. See SetupActivity's own comment for why
 * that split matters: it's the fix for a real on-device bug, not just
 * tidiness.
 */
public class MainActivity extends SDLActivity {

  // SDL's resizable-window default is FULL_USER, which reintroduces portrait
  // on phones with rotation locked. Keep the user's landscape policy instead.
  @Override public void setOrientationBis(int width,int height,boolean resizable,String hint){
    runOnUiThread(()->ScreenOrientation.apply(this));
  }

  private android.hardware.display.DisplayManager refreshManager;
  private boolean refreshListenerRegistered=false;
  private final android.hardware.display.DisplayManager.DisplayListener refreshListener=new android.hardware.display.DisplayManager.DisplayListener(){
    public void onDisplayAdded(int id){reportDisplayRefresh();}
    public void onDisplayRemoved(int id){}
    public void onDisplayChanged(int id){reportDisplayRefresh();}
  };
  private void reportDisplayRefresh(){
    if(!nativeReady)return;
    android.view.Display display=getWindow().getDecorView().getDisplay();
    if(display!=null)try{nativeSetDisplayRefresh(display.getRefreshRate());}catch(UnsatisfiedLinkError ignored){}
  }
  private void watchDisplayRefresh(){
    if(refreshManager==null)refreshManager=(android.hardware.display.DisplayManager)getSystemService(DISPLAY_SERVICE);
    if(refreshManager!=null&&!refreshListenerRegistered){refreshManager.registerDisplayListener(refreshListener,new android.os.Handler(android.os.Looper.getMainLooper()));refreshListenerRegistered=true;}
    reportDisplayRefresh();
  }
  private int displayThermalLevel=0;
  int displayTarget(){
    int requested=PortSettings.selectedFps(this);
    int cap=displayThermalLevel>=2?30:displayThermalLevel==1?60:0;
    return cap>0&&(requested==0||requested>cap)?cap:requested;
  }
  void syncDisplayRate(int thermalLevel){
    displayThermalLevel=thermalLevel;
    DisplayRefresh.apply(getWindow(),displayTarget());
  }
  private VirtualControllerLayout virtualController;
  private final java.util.HashMap<Long,android.view.KeyEvent> mappedButtons=new java.util.HashMap<>();
  @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
    if(virtualController!=null){
      if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN)virtualController.revealMenu();
      if(virtualController.shouldDisableGameplayTouch()){
        // Allow the overlay's Menu button, but never forward gameplay touches
        // to SDL's surface while a physical controller is connected.
        android.view.MotionEvent overlayEvent=android.view.MotionEvent.obtain(event);
        int[] location=new int[2];virtualController.getLocationOnScreen(location);
        overlayEvent.offsetLocation(event.getRawX()-event.getX()-location[0],event.getRawY()-event.getY()-location[1]);
        virtualController.dispatchTouchEvent(overlayEvent);overlayEvent.recycle();
        return true;
      }
    }
    return super.dispatchTouchEvent(event);
  }
  public void revealTouchMenu(){if(virtualController!=null)virtualController.revealMenu();}
  public void hideTouchMenuForController(){if(virtualController!=null)virtualController.onControllerInput();}
  static boolean isControllerKey(android.view.KeyEvent event){
    if(event.getDeviceId()==VirtualControllerLayout.VIRTUAL_DEVICE_ID)return false;
    android.view.InputDevice device=event.getDevice();int source=device!=null?device.getSources():event.getSource();
    return (source&android.view.InputDevice.SOURCE_GAMEPAD)==android.view.InputDevice.SOURCE_GAMEPAD || (source&android.view.InputDevice.SOURCE_JOYSTICK)==android.view.InputDevice.SOURCE_JOYSTICK || (source&android.view.InputDevice.SOURCE_DPAD)==android.view.InputDevice.SOURCE_DPAD;
  }
  @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event){
    if(event.getDeviceId()!=VirtualControllerLayout.VIRTUAL_DEVICE_ID&&(event.getSource()&android.view.InputDevice.SOURCE_JOYSTICK)==android.view.InputDevice.SOURCE_JOYSTICK){
      int[] axes={android.view.MotionEvent.AXIS_X,android.view.MotionEvent.AXIS_Y,android.view.MotionEvent.AXIS_Z,android.view.MotionEvent.AXIS_RZ,android.view.MotionEvent.AXIS_HAT_X,android.view.MotionEvent.AXIS_HAT_Y};
      for(int axis:axes)if(Math.abs(event.getAxisValue(axis))>.25f){hideTouchMenuForController();break;}
    }return super.dispatchGenericMotionEvent(event);
  }
  private final java.util.HashSet<Long> cutsceneStartKeys = new java.util.HashSet<>();
  private static native boolean nativeToggleCutscenePause();
  private static native boolean nativeCutscenePaused();

  boolean handleCutsceneStart(boolean pressed) {
    if (!pressed || !nativeReady || !nativeToggleCutscenePause()) return false;
    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
      if (!isFinishing() && !isDestroyed() && nativeReady && nativeCutscenePaused())
        android.widget.Toast.makeText(this, "Paused · Press Start to resume",
            android.widget.Toast.LENGTH_SHORT).show();
    }, 160);
    return true;
  }

  @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
    if(event.getAction()==android.view.KeyEvent.ACTION_DOWN&&isControllerKey(event))hideTouchMenuForController();
    if(event.getKeyCode()==android.view.KeyEvent.KEYCODE_BUTTON_MODE&&virtualController!=null){if(event.getAction()==android.view.KeyEvent.ACTION_UP)virtualController.openPortMenu();return true;}
    android.view.InputDevice device=event.getDevice();
    if(device!=null&&((device.getSources()&android.view.InputDevice.SOURCE_GAMEPAD)==android.view.InputDevice.SOURCE_GAMEPAD)){
      long token=((long)event.getDeviceId()<<32)|(event.getKeyCode()&0xffffffffL);
      android.view.KeyEvent previous=mappedButtons.get(token);
      int code=event.getKeyCode();
      if(previous!=null)code=previous.getKeyCode();
      else{try{code=Integer.parseInt(PortSettings.prefs(this).getString("map_button_"+code,Integer.toString(code)));}catch(NumberFormatException ignored){}}
      if (cutsceneStartKeys.contains(token)) {
        if (event.getAction() == android.view.KeyEvent.ACTION_UP) cutsceneStartKeys.remove(token);
        return true;
      }
      if (code == android.view.KeyEvent.KEYCODE_BUTTON_START && previous == null &&
          event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 &&
          handleCutsceneStart(true)) {
        cutsceneStartKeys.add(token);
        return true;
      }
      android.view.KeyEvent mapped=new android.view.KeyEvent(event.getDownTime(),event.getEventTime(),event.getAction(),code,event.getRepeatCount(),event.getMetaState(),event.getDeviceId(),event.getScanCode(),event.getFlags(),event.getSource());
      if(event.getAction()==android.view.KeyEvent.ACTION_DOWN)mappedButtons.put(token,mapped);else if(event.getAction()==android.view.KeyEvent.ACTION_UP)mappedButtons.remove(token);
      return super.dispatchKeyEvent(mapped);
    }
    return super.dispatchKeyEvent(event);
  }


  /**
   * bd::gpu::GetFrameStats().fps, exposed by src/platform/android_hud_jni.cpp.
   * Safe to poll from this (UI) thread -- FrameStats is written on the
   * render thread using atomics meant exactly for this kind of cross-thread
   * read (see gpu/frame_stats.cpp).
   */
  public static native int nativeGetCheats();
  public static native boolean nativeSetCheat(int flag,boolean enabled);
  public static native float nativeGetFps();
  public static native void nativeSetDisplayRefresh(float hz);
  public static native boolean nativeRequestFps(int target);
  public static native void nativeRequestSaveAnywhere(boolean enabled);
  public static native void nativeSetThermalLimit(boolean enabled);
  /** Graded thermal cap: 0 = none, 1 = at most 60 FPS, 2 = at most 30 FPS. */
  public static native void nativeSetThermalLevel(int level);
  /** Flushes newly compiled Vulkan pipelines to disk (background thread). */
  public static native void nativeOnPause();

  /**
   * bd::gpu::Video::GetDeviceName() (the Vulkan device name, e.g. "Xclipse
   * 920" or "Adreno 740"), published once after CreateHostDevice succeeds
   * and exposed by src/platform/android_hud_jni.cpp. Returns "unknown"
   * before the device exists yet (during SetupActivity/early boot).
   */
  public static native String nativeGetGpuName();

  /**
   * Writes one line into the native log (Logcat + Documents/reblue_droid_*.txt)
   * via src/platform/android_hud_jni.cpp. Only call after the native libraries
   * are loaded (see diag()).
   */
  public static native void nativeDiagLog(String msg);

  /**
   * True once the game runtime is launching (installer/setup UI is gone).
   * Polled by VirtualControllerLayout to show the on-screen gamepad only
   * during gameplay.
   */
  public static native boolean nativeIsGameRunning();

  /**
   * SDLActivity's default getLibraries() returns {"SDL3", "main"} -- the
   * classic two-library layout, where SDL3 ships as its own libSDL3.so
   * loaded before the app's library. This project builds with
   * SDL_STATIC=ON/SDL_SHARED=OFF (see thirdparty/rexglue-sdk's vendored
   * CMakeLists.txt), so SDL3's code already lives inside libreblue.so --
   * there is no separate libSDL3.so to find.
   *
   * Load order matters: libc++_shared and librexruntime need to already be
   * loaded into the process before libreblue.so (which depends on both) is
   * dlopen'd. Confirmed against WINDROID-EMU's Dante's Inferno Android port
   * (same SDK, same pattern: c++_shared, then their runtime lib, then the
   * game lib last) -- relying on the dynamic linker to resolve these as
   * transitive DT_NEEDED entries on its own was our original approach, and
   * evidently isn't reliable enough here.
   */
  @Override
  protected String[] getLibraries() {
    return new String[] { "c++_shared", "rexruntime", "reblue" };
  }

  @Override protected String[] getArguments() {
    java.util.ArrayList<String> args=new java.util.ArrayList<>();
    String[] inherited=super.getArguments();if(inherited!=null)java.util.Collections.addAll(args,inherited);
    java.util.Collections.addAll(args,PortMenu.launchArguments(this));
    if (getIntent().getBooleanExtra("repair", false)) args.add("--repair");
    return args.toArray(new String[0]);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    // Read SetupActivity's picks before super.onCreate() -- that call is
    // what triggers loadLibraries()/nativeInit(), and the native side
    // (android_bridge.cpp) waits briefly for nativeSetInstallSources()
    // right after, so this needs to be sent as early as possible rather
    // than after native startup is already underway.
    String installRoot = "";
    String disc1 = "";
    String disc2 = "";
    String disc3 = "";
    if (getIntent() != null) {
      installRoot = getIntent().getStringExtra("install_root");
      disc1 = getIntent().getStringExtra("disc1");
      disc2 = getIntent().getStringExtra("disc2");
      disc3 = getIntent().getStringExtra("disc3");
    }
    pendingInstallRoot = installRoot != null ? installRoot : "";
    pendingDisc1 = disc1 != null ? disc1 : "";
    pendingDisc2 = disc2 != null ? disc2 : "";
    pendingDisc3 = disc3 != null ? disc3 : "";

    // v52 FIX: Android gives an app process no HOME / XDG_CONFIG_HOME. The
    // native install registry (install.toml) lives under ~/.config/reblue, so
    // without this "Registry write failed" and every launch re-ran the
    // installer. Must happen BEFORE super.onCreate() starts native code.
    try {
      android.system.Os.setenv("HOME", getFilesDir().getAbsolutePath(), true);
    } catch (Exception e) {
      android.util.Log.e(DIAG_TAG, "could not set HOME", e);
    }

    android.util.Log.e(DIAG_TAG, "MainActivity.onCreate (before super), HOME=" + getFilesDir().getAbsolutePath());
    DriverManager.prepareEnvironment(this);
    ScreenOrientation.apply(this);
    super.onCreate(savedInstanceState);
    ScreenOrientation.apply(this);
    nativeReady = true;
    diag("MainActivity.onCreate (after super, native libs loaded)");
    logPreviousProcessExit();

    // libreblue.so is loaded by the time super.onCreate() returns (see
    // getLibraries() above), so the native symbol exists now.
    nativeSetInstallSources(pendingInstallRoot, pendingDisc1, pendingDisc2, pendingDisc3);

    setupVirtualController();
    org.libsdl.app.SDLActivity.setWindowStyle(true);
    Fullscreen.apply(this);
  }

  /**
   * Attaches the virtual Xbox 360-style gamepad + FPS/RAM/GPU HUD on top of
   * mLayout (SDLActivity's own content view, already holding the Vulkan
   * surface at this point). Both default to on; SharedPreferences let a
   * future settings screen turn either off independently without touching
   * this code.
   */
  private void setupVirtualController() {
    SharedPreferences prefs = getSharedPreferences(VirtualControllerLayout.PREFS, MODE_PRIVATE);
    boolean showGamepad = prefs.getBoolean("show_virtual_controller", true);
    boolean showHud = prefs.getBoolean("show_hud", false);

    if (mLayout != null) {
      runOnUiThread(() -> {
        if (virtualController == null) {
          virtualController = new VirtualControllerLayout(this);
          android.widget.RelativeLayout.LayoutParams lp = new android.widget.RelativeLayout.LayoutParams(
              android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
              android.widget.RelativeLayout.LayoutParams.MATCH_PARENT);
          mLayout.addView(virtualController, lp);
        }

        // v53: the gamepad starts hidden -- it used to sit on top of the
        // installer buttons. VirtualControllerLayout shows it (if enabled in
        // prefs) as soon as nativeIsGameRunning() turns true.
        View controlsContainer = virtualController.findViewById(R.id.layout_controls_container);
        if (controlsContainer != null) {
          controlsContainer.setVisibility(View.GONE);
        }
      });
    }
  }

  // ---- v51 diagnostics: everything below logs with tag "BlueDroid" at ERROR
  // level so it shows up in Logcat with almost any filter. Remove later.
  private static final String DIAG_TAG = "BlueDroid";
  private static volatile boolean nativeReady = false;

  /** Logcat (tag BlueDroid) always; also the native log file once libs are loaded. */
  private static void diag(String msg) {
    android.util.Log.e(DIAG_TAG, msg);
    if (nativeReady) {
      try {
        nativeDiagLog(msg);
      } catch (Throwable t) {
        nativeReady = false;
      }
    }
  }

  private void logPreviousProcessExit() {
    if (android.os.Build.VERSION.SDK_INT < 30) return;
    try {
      android.app.ActivityManager am =
          (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
      java.util.List<android.app.ApplicationExitInfo> list =
          am.getHistoricalProcessExitReasons(getPackageName(), 0, 3);
      for (android.app.ApplicationExitInfo info : list) {
        diag("previous process exit: reason=" + info.getReason()
            + " status=" + info.getStatus() + " pid=" + info.getPid()
            + " time=" + info.getTimestamp() + " description=" + info.getDescription()
            + " (reasons: 1=EXIT_SELF 2=SIGNALED 3=LOW_MEMORY 4=CRASH 5=CRASH_NATIVE 6=ANR)");
      }
    } catch (Throwable t) {
      diag("previous process exit info unavailable: " + t);
    }
  }

  @Override
  protected void onStart() {
    diag("MainActivity.onStart");
    super.onStart();
  }

  @Override
  protected void onResume() {
    diag("MainActivity.onResume");
    super.onResume();
    syncDisplayRate(displayThermalLevel);
    watchDisplayRefresh();
    ScreenOrientation.apply(this);
    Fullscreen.apply(this);
    if (virtualController != null) virtualController.setSessionActive(true);
  }

  @Override public void onWindowFocusChanged(boolean hasFocus){
    super.onWindowFocusChanged(hasFocus);
    if(hasFocus){ScreenOrientation.apply(this);Fullscreen.apply(this);}
  }

  @Override
  protected void onPause() {
    diag("MainActivity.onPause isFinishing=" + isFinishing());
    cutsceneStartKeys.clear();
    if(refreshManager!=null&&refreshListenerRegistered){refreshManager.unregisterDisplayListener(refreshListener);refreshListenerRegistered=false;}
    for(android.view.KeyEvent down:mappedButtons.values())super.dispatchKeyEvent(android.view.KeyEvent.changeAction(down,android.view.KeyEvent.ACTION_UP));
    mappedButtons.clear();
    if (virtualController != null) virtualController.setSessionActive(false);
    // Android can kill a backgrounded game without any native shutdown; save
    // the pipeline cache now so the next launch does not recompile shaders.
    if (nativeReady) { try { nativeOnPause(); } catch (UnsatisfiedLinkError ignored) {} }
    super.onPause();
  }

  @Override
  protected void onStop() {
    diag("MainActivity.onStop isFinishing=" + isFinishing());
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    diag("MainActivity.onDestroy isFinishing=" + isFinishing());
    super.onDestroy();
  }

  /** The stack trace shows WHO asked the Activity to close (native quit vs Java). */
  @Override
  public void finish() {
    diag("MainActivity.finish() called\n" + android.util.Log.getStackTraceString(new Throwable("finish() caller")));
    super.finish();
  }

  private String pendingInstallRoot = "";
  private String pendingDisc1 = "";
  private String pendingDisc2 = "";
  private String pendingDisc3 = "";

  private native void nativeSetInstallSources(
      String installRoot, String disc1, String disc2, String disc3);
}
