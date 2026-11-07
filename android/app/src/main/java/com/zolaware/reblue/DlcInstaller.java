package com.zolaware.reblue;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;

/** Imports marketplace packages from any user-selected SAF folder, including 00000002. */
final class DlcInstaller {
  private static native String nativeInstallPackage(String root,String path);
  private static synchronized void loadLibraries(){
    System.loadLibrary("c++_shared");System.loadLibrary("rexruntime");System.loadLibrary("reblue");
  }
  static String installFolder(Context context,Uri tree,String root) throws IOException {
    loadLibraries();
    ArrayDeque<String> pending=new ArrayDeque<>();
    HashSet<String> visited=new HashSet<>();
    pending.add(DocumentsContract.getTreeDocumentId(tree));
    int installed=0,packages=0,ignored=0;
    ArrayList<String> errors=new ArrayList<>();
    while(!pending.isEmpty()){
      String parent=pending.remove();if(!visited.add(parent))continue;
      Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
      String[] projection={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_DISPLAY_NAME};
      try(Cursor cursor=context.getContentResolver().query(children,projection,null,null,null)){
        if(cursor==null)throw new IOException("Cannot read the selected folder.");
        while(cursor.moveToNext()){
          String id=cursor.getString(0),mime=cursor.getString(1),name=cursor.getString(2);
          if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)){pending.add(id);continue;}
          Uri source=DocumentsContract.buildDocumentUriUsingTree(tree,id);
          try(InputStream raw=context.getContentResolver().openInputStream(source)){
            if(raw==null)throw new IOException("Cannot open "+name);
            BufferedInputStream in=new BufferedInputStream(raw);in.mark(4);
            byte[] magic=new byte[4];int filled=0,n;while(filled<4&&(n=in.read(magic,filled,4-filled))>0)filled+=n;in.reset();
            String signature=new String(magic,java.nio.charset.StandardCharsets.US_ASCII);
            if(!signature.equals("CON ")&&!signature.equals("LIVE")&&!signature.equals("PIRS")){ignored++;continue;}
            packages++;
            File staged=File.createTempFile("dlc-",".stfs",context.getCacheDir());
            try{
              try(OutputStream out=new BufferedOutputStream(new FileOutputStream(staged))){
                byte[] buffer=new byte[131072];int count;
                while((count=in.read(buffer))!=-1)out.write(buffer,0,count);
              }
              String error=nativeInstallPackage(root,staged.getAbsolutePath());
              if(error.isEmpty())installed++;else errors.add(name+": "+error);
            }finally{staged.delete();}
          }catch(IOException e){errors.add(name+": "+e.getMessage());}
        }
      }
    }
    String result=installed+" DLC package(s) installed.";
    if(packages==0)result="No Xbox 360 DLC packages found. Select the extracted DLC folder containing the 00000002 packages. ZIP and RAR files must be extracted first.";
    if(!errors.isEmpty())result+="\n\n"+String.join("\n",errors);
    if(ignored>0)result+="\n"+ignored+" unrelated file(s) skipped.";
    android.util.Log.i("BlueDroid","DLC import: "+result);
    return result;
  }
}
