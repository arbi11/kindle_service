package com.arbi11.quib27;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Local packaging only. The caller supplies an empty private directory. */
final class ExportFiles {
    private ExportFiles() {}

    // Reserve names case-insensitively, including when different input names sanitize
    // to the same path. Keep each UTF-8 path component within filesystem limits.
    static final class Names {
        private final Set<String> used=new HashSet<>();

        String next(String title,String suffix){
            String name=clean(title);
            String candidate=name+suffix;
            for(int n=2;!used.add(candidate.toLowerCase(Locale.ROOT));n++)
                candidate=name+" ("+n+")"+suffix;
            return candidate;
        }
    }

    private static String clean(String title){
        String name=Normalizer.normalize(title,Normalizer.Form.NFC)
            .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]","_")
            .replaceFirst("^[.\\s]+","").strip().replaceAll("[.]{2,}",".");
        // Leave room for extensions and collision suffixes.
        if(name.getBytes(StandardCharsets.UTF_8).length>210){
            int end=0,bytes=0;
            while(end<name.length()){
                int cp=name.codePointAt(end);
                bytes+=cp<=127?1:cp<=2047?2:cp<=65535?3:4;
                if(bytes>210)break;
                end+=Character.charCount(cp);
            }
            name=name.substring(0,end);
        }
        name=name.replaceFirst("[.\\s]+$","");
        if(name.isEmpty())return "Untitled";
        if(name.matches("(?i)(con|aux|prn|nul|com[1-9]|lpt[1-9])(\\..*)?"))return "_"+name;
        return name;
    }

    @FunctionalInterface interface Content {
        void stream(OutputStream out)throws Exception;
        default void write(File target)throws Exception {
            try(OutputStream out=new BufferedOutputStream(new FileOutputStream(target))){stream(out);}
        }
    }

    // A media muxer requires a seekable file. Use a temporary file only when zipping.
    @FunctionalInterface interface Encoder {void write(File output)throws Exception;}
    static Content media(File work,Encoder encoder){
        return new Content(){
            @Override public void write(File target)throws Exception {encoder.write(target);}
            @Override public void stream(OutputStream out)throws Exception {
                File temp=File.createTempFile("audio-",".tmp",work);
                try{
                    write(temp);
                    Files.copy(temp.toPath(),out);
                }finally{Files.deleteIfExists(temp.toPath());}
            }
        };
    }

    /** Folder components are allocated internally via Names, never supplied by the UI. */
    record Entry(String folder,String title,String extension,String singleTitle,Content content) {
        Entry {
            if(!extension.matches("\\.[A-Za-z0-9]{1,10}"))throw new IllegalArgumentException("Invalid file type.");
            if(!folder.isEmpty())for(String part:folder.split("/",-1))
                if(part.isEmpty()||part.startsWith(".")||part.contains("\\")||part.contains(":"))
                    throw new IllegalArgumentException("Invalid export directory.");
        }
    }

    static List<File> write(File dir,String title,List<Entry> items)throws Exception {
        if(items.isEmpty())throw new IllegalArgumentException("Select at least one item to export.");
        String[] existing=dir.list();
        if(existing==null||existing.length!=0)
            throw new IOException("Export requires an empty folder.");
        List<File> files=new ArrayList<>();
        Names names=new Names();
        try {
            if(items.size()<=2){
                for(Entry e:items){
                    File target=new File(dir,names.next(e.singleTitle,e.extension));
                    files.add(target);
                    e.content.write(target);
                }
            }else{
                File target=new File(dir,names.next(title,".zip"));
                files.add(target);
                try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(target)))){
                    Map<String,Names> folders=new HashMap<>();
                    zip.setLevel(1);
                    for(Entry e:items){
                        String file=folders.computeIfAbsent(e.folder,k->new Names()).next(e.title,e.extension);
                        zip.putNextEntry(new ZipEntry(e.folder.isEmpty()?file:e.folder+"/"+file));
                        e.content.stream(zip);
                        zip.closeEntry();
                    }
                }
            }
            return files;
        }catch(Exception e){
            for(File f:files)if(f.exists()&&!f.delete())e.addSuppressed(new IOException("Could not discard export."));
            throw e;
        }
    }
}
