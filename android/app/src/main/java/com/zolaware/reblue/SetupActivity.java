package com.zolaware.reblue;

import android.app.Activity;

import android.content.ClipData;

import android.content.ClipboardManager;

import android.content.Context;

import android.content.Intent;

import android.content.SharedPreferences;

import android.graphics.Color;

import android.net.Uri;

import android.os.Bundle;

import android.view.Gravity;

import android.view.View;

import android.widget.Button;

import android.widget.LinearLayout;

import android.widget.ScrollView;

import android.widget.TextView;

import android.widget.Toast;

import java.io.File;

/**

 * This app's real launcher (see AndroidManifest.xml) -- MainActivity is not.

 *

 * Picking the install folder and the 3 discs used to happen from inside

 * MainActivity's own ImGui-drawn installer wizard, via SDL's native file

 * dialog. That meant a Vulkan-rendering Activity had to be backgrounded

 * (Android's document picker is a whole separate Activity covering the

 * screen) and then resumed mid-render -- and resuming handed back a

 * surface whose BufferQueue Android had already abandoned, which

 * vkCreateSwapchainKHR then refused forever (confirmed on-device: Logcat

 * showed a tight retry loop of "BufferQueue has been abandoned").

 *

 * Splitting this into its own plain Activity, run to completion before

 * MainActivity is ever created, avoids the problem structurally: no Vulkan

 * surface exists yet when the document picker runs, so there's nothing for

 * Android to abandon. This is also how WINDROID-EMU's Dante's Inferno

 * Android port handles it (TitleActivity picks the ISO, then launches

 * MainActivity) -- same underlying SDK, same fix.

 *

 * v48: the "pasta de instalacao" is no longer picked via

 * ACTION_OPEN_DOCUMENT_TREE (SAF). SAF hands back a content:// URI, and the

 * installer (Installer::RunAsync, disc_install.cpp) writes with plain

 * std::ofstream/std::filesystem::create_directories -- those can't write

 * into a content:// tree at all (that needs DocumentsContract, a whole

 * separate write path), which is exactly the "Failed to create: ..."

 * install failure from v46/v47. Worse, even if the install itself were

 * fixed, the GAME's own runtime (VFS/pack scanning, save games, disc

 * re-reads) also uses plain std::filesystem against install_root -- making

 * writing SAF-aware would mean rewriting that whole layer too, not just the

 * installer. Auto-resolving to this app's own external-files directory

 * (getExternalFilesDir()) sidesteps all of it: it's a real absolute path,

 * needs no permission grant on modern Android, and every existing bit of

 * plain-filesystem code (install AND runtime) just works, unmodified. The

 * trade-off is the user can no longer point installation at an arbitrary

 * folder (e.g. an SD card) -- only the 3 discs are still freely pickable

 * via SAF, since disc reading was already fixed to go through

 * OpenForAndroidContentUri() and doesn't touch this problem at all.

 */

public class SetupActivity extends Activity {

  private static final String PREFS = "reblue_setup";

  private static final String[] KEY_DISCS = {"disc1", "disc2", "disc3"};

  private static final int REQUEST_DISC_BASE = 200; // 200, 201, 202

  private SharedPreferences prefs;

  private TextView installRootLabel;

  private final TextView[] discLabels = new TextView[3];

  private String installRootPath;

  private TextView homeStatus;

  private AnimatedBackdrop animatedBackdrop;

  private GamepadNavigation gamepadNavigation;

  private android.app.AlertDialog activePanel;

  private boolean importingDriver;
  private boolean importingDlc;

  @Override

  protected void onCreate(Bundle savedInstanceState) {

    super.onCreate(savedInstanceState);
    ScreenOrientation.apply(this);

    installDiagnostics();

    prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

    DriverManager.recoverInterruptedLaunch(this);

    installRootPath = resolveInstallRoot();

    getWindow().setStatusBarColor(PortUi.BACKGROUND);

    getWindow().setNavigationBarColor(PortUi.BACKGROUND);

    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

    setContentView(buildUi());
    Fullscreen.apply(this);

    gamepadNavigation=new GamepadNavigation(getWindow().getDecorView());

    refreshLabels();

  }

  /**

   * A real, always-writable, no-permission-needed path: this app's own

   * external-files directory (falls back to internal storage on the rare

   * device where external storage isn't available). Created once and

   * reused across launches so repair/re-install finds the same place.

   */

  private String resolveInstallRoot() {

    File base = getExternalFilesDir(null);

    if (base == null) {

      base = getFilesDir();

    }

    File installDir = new File(base, "BlueDragon");

    if (!installDir.exists()) {

      installDir.mkdirs();

    }

    return installDir.getAbsolutePath();

  }

  private View buildUi() {

    android.widget.FrameLayout screen=new android.widget.FrameLayout(this);screen.setBackgroundColor(PortUi.BACKGROUND);

    animatedBackdrop=new AnimatedBackdrop(this);

    screen.addView(animatedBackdrop,new android.widget.FrameLayout.LayoutParams(-1,-1));

    View shade=new View(this);shade.setBackground(new android.graphics.drawable.GradientDrawable(

        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xD9081525,0x800A182B,0x000A182B}));

    screen.addView(shade,new android.widget.FrameLayout.LayoutParams(-1,-1));

    View hints=PortUi.xboxHints(this);

    android.widget.FrameLayout.LayoutParams hintLp=new android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);

    hintLp.setMargins(dp(16),dp(20),dp(24),0);screen.addView(hints,hintLp);

    LinearLayout menu=PortUi.column(this);menu.setPadding(dp(30),dp(20),dp(16),dp(14));

    TextView eyebrow=PortUi.text(this,"BLUE DRAGON RECOMP  /  ANDROID",12,0xFFECC68D);eyebrow.setLetterSpacing(.16f);menu.addView(eyebrow);

    android.widget.ImageView logo=new android.widget.ImageView(this);
    logo.setImageResource(R.drawable.launcher_logo);logo.setContentDescription("Blue Dragon Recomp");
    logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);logo.setAdjustViewBounds(true);
    LinearLayout.LayoutParams logoLp=new LinearLayout.LayoutParams(-1,dp(164));logoLp.bottomMargin=dp(10);menu.addView(logo,logoLp);

    AdventureButton play=addMenuButton(menu,"Play",v->launchMainActivity());

    addMenuButton(menu,"Options",v->showOptions());

    addMenuButton(menu,"Game files",v->showGameFiles());

    addMenuButton(menu,"Quit",v->confirmQuit());

    homeStatus=PortUi.text(this,"",13,0xFFE2D6B9);homeStatus.setPadding(dp(5),dp(16),0,0);menu.addView(homeStatus);

    ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.addView(menu);

    int width=Math.min(dp(350),(int)(getResources().getDisplayMetrics().widthPixels*.48f));

    android.widget.FrameLayout.LayoutParams menuLp=new android.widget.FrameLayout.LayoutParams(Math.max(dp(230),width),-1,Gravity.START);screen.addView(scroll,menuLp);

    TextView credit=PortUi.text(this,"Unofficial port by JayElDragon",11,0xFFD0D8DF);
    credit.setBackground(PortUi.background(this,0x90091321,10));credit.setPadding(dp(10),dp(5),dp(10),dp(5));

    android.widget.FrameLayout.LayoutParams creditLp=new android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.END);

    creditLp.setMargins(dp(12),0,dp(22),dp(16));screen.addView(credit,creditLp);

    play.post(()->{play.requestFocus();});return screen;

  }

  private AdventureButton addMenuButton(LinearLayout parent,String title,View.OnClickListener action){

    AdventureButton b=new AdventureButton(this,title);b.setOnClickListener(action);

    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(54));lp.bottomMargin=dp(6);parent.addView(b,lp);return b;

  }

  private void showOptions(){if(activePanel!=null)activePanel.dismiss();activePanel=PortMenu.showSettings(this,false,null,null,null,()->pickDriver());}
  private void showGameFiles(){

    LinearLayout content=PortUi.card(this);PortUi.heading(content,"Game files","Select your three Blue Dragon disc images. Your choices are saved.");

    for(int i=0;i<3;i++){final int index=i;Button choose=PortUi.button(this,"Choose disc "+(i+1),false);choose.setOnClickListener(v->pickDisc(index));content.addView(choose);

      discLabels[i]=PortUi.text(this,"",13,PortUi.MUTED);discLabels[i].setPadding(0,dp(5),0,dp(14));content.addView(discLabels[i]);}

    Button dlc=PortUi.button(this,"Install DLC",false);
    dlc.setOnClickListener(v->{if(activePanel!=null)activePanel.dismiss();pickDlcFolder();});content.addView(dlc);
    content.addView(PortUi.text(this,"Select your DLC folder. Packages inside subfolders such as 00000002 are found automatically.",13,PortUi.MUTED));

    Button repair=PortUi.button(this,"Verify / Repair",false);
    repair.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
        .setTitle("Verify / Repair").setMessage("Check the installed files against your three discs and copy missing or incomplete files.")
        .setNegativeButton("Cancel",null).setPositiveButton("Verify / Repair",(d,w)->launchMainActivity(true)).show());
    content.addView(repair);
    Button mod=PortUi.button(this,"Import mod ZIP",false);
    mod.setOnClickListener(v->pickMod());content.addView(mod);

    Button path=PortUi.button(this,"Copy installation folder",false);path.setOnClickListener(v->copyInstallRootToClipboard());content.addView(path);

    installRootLabel=PortUi.text(this,"",12,PortUi.MUTED);installRootLabel.setPadding(0,dp(10),0,0);content.addView(installRootLabel);

    Button install=PortUi.button(this,"Install & Play",true);install.setOnClickListener(v->launchMainActivity());content.addView(install);
    content.addView(PortUi.text(this,"The port reads your disc images and copies the game files into its own installation folder.",13,PortUi.MUTED));
    refreshLabels();showPanel("Game files",content);

  }

  private void showPanel(String title,View content){

    ScrollView scroll=new ScrollView(this);scroll.addView(content);

    android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("Back",null).create();

    if(activePanel!=null)activePanel.dismiss();activePanel=dialog;

    dialog.show();

    // Same full-screen panel as the in-game settings (PortMenu.showSettings):
    // the default dialog size left Options and Game files cramped.
    android.view.Window window=dialog.getWindow();

    if(window!=null){
      window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(PortUi.BACKGROUND));
      window.setLayout(-1,-1);
      window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
      window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    GamepadNavigation.wireDialog(dialog);

  }

  private void confirmQuit(){

    android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Quit Blue Dragon Recomp?").setMessage("Your game files and settings will be kept.")

      .setNegativeButton("Cancel",null).setPositiveButton("Quit",(d,w)->finish()).create();dialog.show();GamepadNavigation.wireDialog(dialog);

  }

  @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){

    int key=event.getKeyCode();

    if(gamepadNavigation!=null&&gamepadNavigation.key(event))return true;

    if(key==android.view.KeyEvent.KEYCODE_BUTTON_B){if(event.getAction()==android.view.KeyEvent.ACTION_UP)confirmQuit();return true;}

    return super.dispatchKeyEvent(event);

  }

  @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event){return gamepadNavigation!=null&&gamepadNavigation.motion(event)||super.dispatchGenericMotionEvent(event);}

  @Override protected void onResume(){super.onResume();ScreenOrientation.apply(this);Fullscreen.apply(this);if(animatedBackdrop!=null)animatedBackdrop.setActive(true);if(homeStatus!=null)refreshLabels();}

  @Override protected void onPause(){if(gamepadNavigation!=null)gamepadNavigation.stop();if(animatedBackdrop!=null)animatedBackdrop.setActive(false);super.onPause();}

  @Override public void onWindowFocusChanged(boolean hasFocus){super.onWindowFocusChanged(hasFocus);if(hasFocus){ScreenOrientation.apply(this);Fullscreen.apply(this);}}

  private interface OnClick {

    void onClick(View v);

  }

  private View row(String label, OnClick onClick, TextView statusLabel) {

    LinearLayout row = new LinearLayout(this);

    row.setOrientation(LinearLayout.HORIZONTAL);

    row.setPadding(0, dp(8), 0, dp(8));

    Button button = new Button(this);

    button.setText(label);

    button.setOnClickListener(onClick::onClick);

    row.addView(button);

    LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(

        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

    statusLp.leftMargin = dp(12);

    statusLp.gravity = Gravity.CENTER_VERTICAL;

    statusLabel.setLayoutParams(statusLp);

    row.addView(statusLabel);

    return row;

  }

  private TextView makeLabel() {

    TextView label = new TextView(this);

    label.setTextColor(Color.LTGRAY);

    label.setMaxLines(3);

    return label;

  }

  private void copyInstallRootToClipboard() {

    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);

    if (clipboard != null) {

      clipboard.setPrimaryClip(ClipData.newPlainText("Installation folder", installRootPath));

    }

    Toast.makeText(this, "Installation folder copied", Toast.LENGTH_SHORT).show();

  }

  private void pickDlcFolder(){
    if(importingDlc){Toast.makeText(this,"DLC installation is already running.",Toast.LENGTH_LONG).show();return;}
    Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    startActivityForResult(intent,302);
  }

  private void importDlcFolder(Uri folder){
    if(importingDlc)return;
    importingDlc=true;
    android.app.ProgressDialog progress=new android.app.ProgressDialog(this);
    progress.setTitle("Install DLC");progress.setMessage("Reading DLC folder…");
    progress.setIndeterminate(true);progress.setCancelable(false);progress.show();
    new Thread(()->{
      String result;
      try{result=DlcInstaller.installFolder(this,folder,installRootPath);}
      catch(Exception|LinkageError e){android.util.Log.e("BlueDroid","DLC import failed",e);result="DLC installation failed: "+e.getMessage();}
      final String message=result;
      runOnUiThread(()->{importingDlc=false;if(!isDestroyed()){progress.dismiss();
        if(!isFinishing()){android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
          .setTitle("Install DLC").setMessage(message).setPositiveButton("OK",null).create();
          dialog.show();GamepadNavigation.wireDialog(dialog);refreshLabels();}}});
    },"DlcInstall").start();
  }

  private boolean importingMod;

  private void pickMod() {
    if (importingMod) return;
    if (activePanel != null) activePanel.dismiss();
    Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    picker.addCategory(Intent.CATEGORY_OPENABLE);
    picker.setType("*/*");
    try { startActivityForResult(picker, 303); }
    catch (android.content.ActivityNotFoundException e) {
      Toast.makeText(this, "No Android file picker is available.", Toast.LENGTH_LONG).show();
    }
  }

  private void importMod(Uri uri) {
    if (importingMod) return;
    importingMod = true;
    android.app.ProgressDialog progress = android.app.ProgressDialog.show(
        this, "Import mod ZIP", "Importing…", true, false);
    new Thread(() -> {
      String message;
      try {
        ModImporter.importZip(this, uri, installRootPath);
        message = "Mod installed and enabled. Manage it in the in-game mod manager.";
      } catch (Exception | LinkageError e) {
        android.util.Log.e("BlueDroid", "Mod import failed", e);
        message = "Mod import failed: " + e.getMessage();
      }
      final String result = message;
      runOnUiThread(() -> {
        importingMod = false;
        if (isFinishing() || isDestroyed()) return;
        progress.dismiss();
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setTitle("Import mod ZIP").setMessage(result).setPositiveButton("OK",null).create();
        dialog.show();
        GamepadNavigation.wireDialog(dialog);
      });
    }, "ModImport").start();
  }

  private void pickDriver(){

    if(importingDriver){Toast.makeText(this,"A driver import is already running.",Toast.LENGTH_SHORT).show();return;}

    if(activePanel!=null)activePanel.dismiss();

    Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("*/*");

    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(intent,301);

  }

  private void pickDisc(int index) {

    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);

    intent.addCategory(Intent.CATEGORY_OPENABLE);

    intent.setType("*/*");

    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);

    startActivityForResult(intent, REQUEST_DISC_BASE + index);

  }

  @Override

  protected void onActivityResult(int requestCode, int resultCode, Intent data) {

    super.onActivityResult(requestCode, resultCode, data);

    if (resultCode != RESULT_OK || data == null || data.getData() == null) {

      return;

    }

    Uri uri = data.getData();
    if(requestCode==302){importDlcFolder(uri);return;}
    if(requestCode==303){importMod(uri);return;}


    if(requestCode==301){

      importingDriver=true;Toast.makeText(this,"Importing driver…",Toast.LENGTH_SHORT).show();

      new Thread(()->{

        String message;

        try{message="Imported "+DriverManager.importZip(this,uri)+". Select it in Options to activate.";}

        catch(Exception e){message="Driver import failed: "+e.getMessage();}

        final String result=message;

        runOnUiThread(()->{importingDriver=false;if(!isFinishing()&&!isDestroyed()){Toast.makeText(this,result,Toast.LENGTH_LONG).show();showOptions();}});

      },"DriverImport").start();return;

    }

    if (requestCode >= REQUEST_DISC_BASE && requestCode < REQUEST_DISC_BASE + 3) {

      try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}

      catch(SecurityException e){Toast.makeText(this,"This provider may require selecting the disc again after restarting.",Toast.LENGTH_LONG).show();}

      int index = requestCode - REQUEST_DISC_BASE;

      prefs.edit().putString(KEY_DISCS[index], uri.toString()).apply();

    }

    refreshLabels();

  }

  private void refreshLabels() {

    if(installRootLabel!=null)installRootLabel.setText(installRootPath);

    boolean installed=new File(installRootPath,"game/default.xex").isFile();

    boolean selected=true;for(String key:KEY_DISCS)selected &= !prefs.getString(key,"").isEmpty();

    if(homeStatus!=null)homeStatus.setText((installed?"Game installed":selected?"Discs selected · Ready for setup":"Choose your discs in Game files")+"\n"+profileSummary());

    for (int i = 0; i < 3; i++) {

      if(discLabels[i]!=null)discLabels[i].setText(shortLabel(prefs.getString(KEY_DISCS[i], null)));

    }

  }

  private String shortLabel(String uriString) {

    if (uriString == null) {

      return "Not selected";

    }

    Uri uri = Uri.parse(uriString);

    String path = uri.getLastPathSegment();

    return path != null ? path : uriString;

  }

  protected void launchMainActivity() { launchMainActivity(false); }

  private void launchMainActivity(boolean repair) {
    if (importingMod || importingDlc) return;

    boolean installed=new File(installRootPath,"game/default.xex").isFile();

    if(!installed || repair){for(String key:KEY_DISCS)if(prefs.getString(key,"").isEmpty()){showGameFiles();Toast.makeText(this,"Choose your three Xbox 360 disc images, then select Install & Play.",Toast.LENGTH_LONG).show();return;}}

    Intent intent = new Intent(this, MainActivity.class);

    intent.putExtra("install_root", installRootPath);
    intent.putExtra("repair", repair);

    intent.putExtra("disc1", prefs.getString(KEY_DISCS[0], ""));

    intent.putExtra("disc2", prefs.getString(KEY_DISCS[1], ""));

    intent.putExtra("disc3", prefs.getString(KEY_DISCS[2], ""));

    startActivity(intent);

    finish();

  }

  private String profileSummary(){

    return PortSettings.profileLabel(PortSettings.prefs(this).getString("performance_profile","quiet"));

  }

  private int dp(int value) {

    float density = getResources().getDisplayMetrics().density;

    return Math.round(value * density);

  }

  // ---- v51 diagnostics (tag "BlueDroid", ERROR level so any filter shows it) ----

  private static final String DIAG_TAG = "BlueDroid";

  private void installDiagnostics() {

    android.util.Log.e(DIAG_TAG, "SetupActivity.onCreate, sdk=" + android.os.Build.VERSION.SDK_INT

        + " device=" + android.os.Build.MODEL + " abi=" + android.os.Build.SUPPORTED_ABIS[0]);

    // Uncaught Java exceptions: log, then hand over to the previous handler.

    final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();

    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {

      android.util.Log.e(DIAG_TAG, "UNCAUGHT Java exception on thread " + thread.getName(), throwable);

      if (previous != null) previous.uncaughtException(thread, throwable);

    });

    logPreviousProcessExit();

  }

  /**

   * Android remembers WHY the previous process of this app ended. This tells a

   * native crash (5) apart from the app quitting by itself (1), being killed

   * (2), low memory (3), etc -- even if Logcat missed the moment it happened.

   */

  private void logPreviousProcessExit() {

    if (android.os.Build.VERSION.SDK_INT < 30) return;

    try {

      android.app.ActivityManager am =

          (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);

      java.util.List<android.app.ApplicationExitInfo> list =

          am.getHistoricalProcessExitReasons(getPackageName(), 0, 5);

      for (android.app.ApplicationExitInfo info : list) {

        android.util.Log.e(DIAG_TAG, "previous process exit: reason=" + info.getReason() + " ("

            + exitReasonName(info.getReason()) + ") status=" + info.getStatus()

            + " importance=" + info.getImportance() + " pid=" + info.getPid()

            + " time=" + info.getTimestamp() + " description=" + info.getDescription());

      }

      if (list.isEmpty()) android.util.Log.e(DIAG_TAG, "previous process exit: none recorded");

    } catch (Throwable t) {

      android.util.Log.e(DIAG_TAG, "previous process exit info unavailable", t);

    }

  }

  private static String exitReasonName(int r) {

    switch (r) {

      case 1: return "EXIT_SELF (app closed itself)";

      case 2: return "SIGNALED (killed by signal)";

      case 3: return "LOW_MEMORY";

      case 4: return "CRASH (Java)";

      case 5: return "CRASH_NATIVE";

      case 6: return "ANR";

      case 7: return "INITIALIZATION_FAILURE";

      case 8: return "PERMISSION_CHANGE";

      case 9: return "EXCESSIVE_RESOURCE_USAGE";

      case 10: return "USER_REQUESTED";

      case 11: return "USER_STOPPED";

      case 12: return "DEPENDENCY_DIED";

      case 13: return "OTHER";

      case 14: return "FREEZER";

      case 15: return "PACKAGE_STATE_CHANGE";

      case 16: return "PACKAGE_UPDATED";

      default: return "UNKNOWN";

    }

  }

}

