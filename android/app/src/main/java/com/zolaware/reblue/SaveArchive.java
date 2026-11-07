package com.zolaware.reblue;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Save-only archives. No configuration, DLC, credentials or game assets. */
final class SaveArchive {
  static final long MAX_FILE=16L*1024*1024, MAX_TOTAL=128L*1024*1024;
  static boolean slot(String name){return name.matches("bd_data_[0-9]{3}_[0-9]{3}");}
  static List<File> saves(File root)throws IOException{
    List<File> out=new ArrayList<>();File[] dirs=root.listFiles();
    if(dirs!=null)for(File dir:dirs){File f=new File(dir,"savegame.dat");
      if(slot(dir.getName())&&f.isFile()&&!Files.isSymbolicLink(dir.toPath())&&!Files.isSymbolicLink(f.toPath()))out.add(f);}
    out.sort(Comparator.comparing(File::getPath));return out;
  }
  static long copy(InputStream in,OutputStream out,long limit)throws IOException{
    byte[] b=new byte[32768];long n=0;int read;
    while((read=in.read(b))!=-1){n+=read;if(n>limit)throw new IOException("Save file/archive exceeds the size limit.");out.write(b,0,read);}return n;
  }
  static void exportZip(File root,OutputStream stream)throws IOException{
    List<File> files=saves(root);if(files.isEmpty())throw new IOException("No saved games found. Save in the game first.");
    try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(stream))){
      long total=0;for(File f:files){zip.putNextEntry(new ZipEntry(f.getParentFile().getName()+"/savegame.dat"));
        try(InputStream in=new FileInputStream(f)){total+=copy(in,zip,Math.min(MAX_FILE,MAX_TOTAL-total));}zip.closeEntry();}
    }
  }
  private static final java.util.regex.Pattern ARCHIVE_SLOT = java.util.regex.Pattern.compile(
      "((?:[^/]+/)*(?:saves/)?)?(bd_data_[0-9]{3}_[0-9]{3})/savegame\\.dat",
      java.util.regex.Pattern.CASE_INSENSITIVE);

  private static String archiveName(String input, boolean directory) throws IOException {
    String name = input.replace('\\', '/');
    if (directory && name.endsWith("/")) name = name.substring(0, name.length()-1);
    if (name.length() > 1024) throw new IOException("Archive path is too long.");
    for (String part : name.split("/", -1)) {
      if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf(':') >= 0)
        throw new IOException("Invalid archive path.");
    }
    return name;
  }

  private static int extractArchive(InputStream input, File stage) throws IOException {
    Set<String> slots = new HashSet<>();
    String saveRoot = null;
    long total = 0;
    OutputStream discard = new OutputStream() {
      @Override public void write(int value) {}
      @Override public void write(byte[] bytes, int offset, int length) {}
    };
    try (ZipInputStream zip = new ZipInputStream(input)) {
      ZipEntry entry;
      int entries = 0;
      while ((entry = zip.getNextEntry()) != null) {
        if (++entries > 256) throw new IOException("Too many archive entries. ZIP one profile's saves folder.");
        String name = archiveName(entry.getName(), entry.isDirectory());
        java.util.regex.Matcher match = ARCHIVE_SLOT.matcher(name);
        if (!entry.isDirectory() && match.matches()) {
          String prefix = match.group(1) == null ? "" : match.group(1);
          if (!prefix.isEmpty() && !prefix.toLowerCase(Locale.ROOT).endsWith("saves/"))
            throw new IOException("ZIP the saves folder or its save-slot folders.");
          if (saveRoot == null) saveRoot = prefix;
          else if (!saveRoot.equals(prefix)) throw new IOException("ZIP must contain saves from one profile.");
          String slot = match.group(2).toLowerCase(Locale.ROOT);
          if (!slots.add(slot) || slots.size() > 30) throw new IOException("Duplicate or too many save slots.");
          File out = new File(stage, slot + "/savegame.dat");
          mkdir(out.getParentFile());
          try (OutputStream dst = new FileOutputStream(out)) {
            total += copy(zip, dst, Math.min(MAX_FILE, MAX_TOTAL - total));
          }
          validate(out);
        } else {
          // Profile metadata is not imported. Drain it with the same byte budget.
          total += copy(zip, discard, Math.min(MAX_FILE, MAX_TOTAL - total));
        }
        zip.closeEntry();
      }
    }
    return slots.size();
  }

  static void validate(File file)throws IOException{
    if(file.length()<16||file.length()>MAX_FILE)throw new IOException("Invalid or empty savegame.dat.");
    try(InputStream in=new FileInputStream(file)){byte[] head=new byte[4];if(in.read(head)!=4)throw new IOException("Invalid save.");
      String magic=new String(head,java.nio.charset.StandardCharsets.US_ASCII);
      if(magic.equals("CON ")||magic.equals("LIVE")||magic.equals("PIRS"))throw new IOException("Extract savegame.dat from the Xbox container before importing.");}
  }
  static void mkdir(File f)throws IOException{if(!f.isDirectory()&&!f.mkdirs())throw new IOException("Cannot create save directory.");}
  static void deleteTree(File f)throws IOException{
    if(!f.exists())return;
    if(f.isDirectory()&&!Files.isSymbolicLink(f.toPath())){File[] children=f.listFiles();if(children!=null)for(File c:children)deleteTree(c);}
    if(!f.delete())throw new IOException("Cannot remove temporary save file.");
  }
  static void copyExisting(File root,File stage)throws IOException{
    for(File f:saves(root)){File dst=new File(stage,f.getParentFile().getName()+"/savegame.dat");mkdir(dst.getParentFile());Files.copy(f.toPath(),dst.toPath(),StandardCopyOption.REPLACE_EXISTING);}
  }
  /** Extract and validate completely before touching the installed save tree. */
  static String importSave(File root,InputStream source,String rawSlot)throws IOException{
    File parent=root.getParentFile();mkdir(parent);
    File stage=Files.createTempDirectory(parent.toPath(),"save-import-").toFile();
    File backup=null;boolean committed=false;
    try{
      copyExisting(root,stage);int count=0;long total=0;
      BufferedInputStream in=new BufferedInputStream(source);in.mark(4);int a=in.read(),b=in.read();in.reset();
      if(a=='P'&&b=='K'){
        count=extractArchive(in,stage);
      }else{
        if(!slot(rawSlot))throw new IOException("Choose a valid destination slot.");
        File out=new File(stage,rawSlot+"/savegame.dat");mkdir(out.getParentFile());
        try(InputStream src=in;OutputStream dst=new FileOutputStream(out)){copy(src,dst,MAX_FILE);}validate(out);count=1;
      }
      if(count==0)throw new IOException("The archive contains no save files.");
      // Same-filesystem rename; retain the complete previous tree for recovery.
      if(root.exists()){
        File backups=new File(parent,"save-backups");mkdir(backups);
        backup=new File(backups,"before-import-"+System.currentTimeMillis()+"-"+UUID.randomUUID().toString().substring(0,8));
        Files.move(root.toPath(),backup.toPath());
      }
      try{Files.move(stage.toPath(),root.toPath());committed=true;}
      catch(IOException failure){if(backup!=null&&!root.exists())Files.move(backup.toPath(),root.toPath());throw failure;}
      return "Imported "+count+" save slot(s)."+(backup!=null?" Previous saves were backed up locally.":"");
    }finally{if(!committed)deleteTree(stage);}
  }
}
