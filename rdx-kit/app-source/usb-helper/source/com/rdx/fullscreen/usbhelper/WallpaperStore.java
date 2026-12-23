package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class WallpaperStore {
    static File file(Context context,int driver) {
        return new File(context.getFilesDir(),"cockpit-photo-"+driver+".jpg");
    }

    static boolean save(Context context,int driver,byte[] data) {
        if(driver<0 || driver>2 || data==null || data.length<4 || data.length>WallpaperGrant.LIMIT
                || data[0]!=(byte)0xff || data[1]!=(byte)0xd8
                || data[data.length-2]!=(byte)0xff || data[data.length-1]!=(byte)0xd9) return false;
        AtomicFile target=new AtomicFile(file(context,driver));
        FileOutputStream output=null;
        Bitmap image=null;
        try {
            BitmapFactory.Options opt=new BitmapFactory.Options();
            opt.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,opt);
            if(!"image/jpeg".equals(opt.outMimeType) || opt.outWidth!=1920 || opt.outHeight!=720) return false;
            opt.inJustDecodeBounds=false;
            opt.inPreferredConfig=Bitmap.Config.RGB_565;
            image=BitmapFactory.decodeByteArray(data,0,data.length,opt);
            if(image==null) return false;
            output=target.startWrite();
            output.write(data);
            target.finishWrite(output);
            return true;
        } catch(IOException | RuntimeException | OutOfMemoryError error) {
            if(output!=null) target.failWrite(output);
            return false;
        } finally {
            if(image!=null) image.recycle();
        }
    }
}
