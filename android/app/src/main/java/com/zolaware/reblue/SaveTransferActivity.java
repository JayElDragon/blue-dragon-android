package com.zolaware.reblue;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.net.Uri;
import android.widget.Toast;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Plain activity keeps document pickers and file transfer off the render UI. */
public final class SaveTransferActivity extends Activity {
  private boolean importing,busy;
  private static final int PICK=840;
  static void open(Context c,boolean importing){
    if(importing&&c instanceof MainActivity){Toast.makeText(c,"Close the game and import from Game on the launcher.",Toast.LENGTH_LONG).show();return;}
    c.startActivity(new Intent(c,SaveTransferActivity.class).putExtra("import",importing));
  }
  private File saves(){
    File base=getExternalFilesDir(null);if(base==null)base=getFilesDir();
    String root=getSharedPreferences("reblue_setup",MODE_PRIVATE).getString("install_root",new File(base,"BlueDragon").getAbsolutePath());
    return new File(root,"profiles/default/saves");
  }
  @Override protected void onCreate(Bundle state){
    super.onCreate(state);ScreenOrientation.apply(this);Fullscreen.apply(this);
    importing=getIntent().getBooleanExtra("import",false);
    if(state!=null)return;
    if(!importing)try{if(SaveArchive.saves(saves()).isEmpty()){show("No saved games found. Save in the game first.");return;}}catch(IOException e){show(e.getMessage());return;}
    Intent picker=new Intent(importing?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT);
    picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType(importing?"*/*":"application/zip");
    if(!importing)picker.putExtra(Intent.EXTRA_TITLE,"Blue Dragon saves "+new SimpleDateFormat("yyyy-MM-dd HH-mm",Locale.US).format(new Date())+".zip");
    try{startActivityForResult(picker,PICK);}catch(ActivityNotFoundException e){show("No Android document picker is available.");}
  }
  @Override protected void onActivityResult(int request,int result,Intent data){
    super.onActivityResult(request,result,data);if(request!=PICK)return;
    if(result!=RESULT_OK||data==null||data.getData()==null){finish();return;}
    Uri uri=data.getData();
    if(importing){
      boolean zip=false;
      try(InputStream in=getContentResolver().openInputStream(uri)){zip=in!=null&&in.read()=='P'&&in.read()=='K';}catch(IOException failure){show("Cannot read the selected file.");return;}
      if(zip){new AlertDialog.Builder(this).setTitle("Import saved slots")
        .setMessage("Import the save slots from this Android or PC ZIP? Matching slots will be replaced after a local backup. Other slots are kept.")
        .setPositiveButton("Import",(d,w)->transfer(uri,null)).setNegativeButton("Cancel",(d,w)->finish()).setOnCancelListener(d->finish()).show();return;}
      String[] slots=new String[30];for(int i=0;i<30;i++)slots[i]="Slot "+(i+1);
      new AlertDialog.Builder(this).setTitle("Import save files")
        .setMessage("Choose a destination for this extracted savegame.dat. Its previous contents will be backed up before replacement.")
        .setPositiveButton("Choose slot / Continue",(d,w)->new AlertDialog.Builder(this).setTitle("Destination for a single savegame.dat")
          .setItems(slots,(dialog,index)->transfer(uri,String.format(Locale.US,"bd_data_000_%03d",index)))
          .setNegativeButton("Cancel",(dialog,w2)->finish()).setOnCancelListener(dialog->finish()).show())
        .setNegativeButton("Cancel",(d,w)->finish()).setOnCancelListener(d->finish()).show();
    }else transfer(uri,null);
  }
  private void transfer(Uri uri,String slot){
    if(busy)return;busy=true;
    ProgressDialog progress=ProgressDialog.show(this,importing?"Importing saves":"Exporting saves","Please wait…",true,false);
    new Thread(()->{
      String message;
      try{
        if(importing){try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("Cannot read the selected file.");message=SaveArchive.importSave(saves(),in,slot);}}
        else{try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("Cannot write the selected file.");SaveArchive.exportZip(saves(),out);}message="Saved games exported. On PC, close re:Blue and extract the slot folders into profiles/<your profile>/saves." ;}
      }catch(Exception e){android.util.Log.e("BlueDroid","Save transfer failed",e);message="Save transfer failed: "+e.getMessage();}
      final String done=message;runOnUiThread(()->{busy=false;if(!isDestroyed()){progress.dismiss();show(done);}});
    },"SaveTransfer").start();
  }
  private void show(String message){if(isFinishing())return;new AlertDialog.Builder(this).setTitle(importing?"Import save files":"Export save files").setMessage(message).setPositiveButton("OK",(d,w)->finish()).setOnCancelListener(d->finish()).show();}
  @Override public void onBackPressed(){if(!busy)super.onBackPressed();}
}
