package com.ysk.hackuracast;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Only the selected image is read. Re-encoding removes metadata and unused image areas. */
final class WallpaperPicker {
    static final int REQUEST=107;
    private final Activity activity;
    private final TextView status;
    private int generation;

    WallpaperPicker(Activity owner, TextView label) { activity=owner; status=label; }
    private void setStatus(String text) {
        CastService.photoStatus = text;
        status.setText(text);
    }
    void choose() {
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { activity.startActivityForResult(pick,REQUEST); }
        catch(android.content.ActivityNotFoundException e) { setStatus("No image picker available."); }
    }
    void prepare(Uri uri) {
        int token=++generation;
        setStatus("Preparing preview\u2026");
        new Thread(()->{
            try {
                Bitmap photo=ImageDecoder.decodeBitmap(ImageDecoder.createSource(activity.getContentResolver(),uri),
                    (decoder,info,source)->{
                        int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                        float scale=Math.min(1f,2560f/Math.max(w,h));
                        decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
                activity.runOnUiThread(()->{
                    if(valid(token)) { setStatus("Preview ready"); preview(photo,token); }
                    else { photo.recycle(); }
                });
            } catch(Exception | OutOfMemoryError error) {
                activity.runOnUiThread(()->{if(valid(token)) setStatus("Cannot open this image. Choose a different photo.");});
            }
        },"Wallpaper-preview").start();
    }
    private boolean valid(int token) {
        return generation==token && !activity.isFinishing() && !activity.isDestroyed();
    }
    static Rect crop(int w,int h,float position) {
        int cw=Math.min(w,Math.max(1,Math.round(h*8f/3f)));
        int ch=Math.min(h,Math.max(1,Math.round(w*3f/8f)));
        int left=Math.round((w-cw)*position),top=Math.round((h-ch)*position);
        return new Rect(left,top,left+cw,top+ch);
    }
    private void preview(Bitmap photo,int token) {
        LinearLayout panel=new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);
        panel.setPadding(pad,pad,pad,pad);
        SeekBar position=new SeekBar(activity);
        position.setMax(100); position.setProgress(50);
        View frame=new View(activity) {
            final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
            @Override protected void onMeasure(int ws,int hs) {
                int w=MeasureSpec.getSize(ws); setMeasuredDimension(w,Math.round(w*3f/8f));
            }
            @Override protected void onDraw(Canvas c) {
                c.drawColor(Color.BLACK);
                if (photo.isRecycled()) return;
                c.drawBitmap(photo,crop(photo.getWidth(),photo.getHeight(),position.getProgress()/100f),
                        new Rect(0,0,getWidth(),getHeight()),paint);
                c.drawColor(0x66000000);
            }
        };
        panel.addView(frame,new LinearLayout.LayoutParams(-1,-2));
        panel.addView(position);
        position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int v,boolean user){frame.invalidate();}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        TextView help=new TextView(activity);
        help.setText("Adjust the crop. In Cockpit Menu → Appearance, tap Receive photo. Use a trusted network while parked.");
        panel.addView(help);
        ScrollView scroll=new ScrollView(activity); scroll.addView(panel);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("Launcher wallpaper").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Send photo",null).show();
        final boolean[] sending = new boolean[] { false };
        dialog.setOnDismissListener(d -> {
            if (!sending[0]) {
                frame.postDelayed(() -> {
                    if (!sending[0] && !photo.isRecycled()) photo.recycle();
                }, 400);
            }
        });
        dialog.getButton(-1).setOnClickListener(v->{
            CastService.PhotoLink link=CastService.photoLink;
            if(link==null || !link.ready()) {
                if(!CastService.isRunning) {
                    help.setText("Not connected to vehicle. Tap 'Connect Hands-Free Standby' first.");
                } else if(CastService.activeMode!=CastService.MODE_STANDBY) {
                    help.setText("Return to the car Launcher first (exit YouTube/Browser), then tap 'Receive photo' on the car.");
                } else {
                    help.setText("Connected! Now tap 'Receive photo' on the car (Cockpit Menu \u2192 Appearance), then tap Send photo again.");
                }
                return;
            }
            float offset=position.getProgress()/100f;
            sending[0] = true;
            dialog.dismiss();
            setStatus("Sending wallpaper\u2026");
            new Thread(()->{
                Bitmap result=null;
                try {
                    result=Bitmap.createBitmap(1920,720,Bitmap.Config.ARGB_8888);
                    Canvas c=new Canvas(result);
                    c.drawColor(Color.BLACK);
                    c.drawBitmap(photo,crop(photo.getWidth(),photo.getHeight(),offset),
                            new Rect(0,0,1920,720),new Paint(Paint.FILTER_BITMAP_FLAG));
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    if(!result.compress(Bitmap.CompressFormat.JPEG,88,bytes)) throw new IOException();
                    if(bytes.size()>1572864) {
                        bytes.reset();
                        if(!result.compress(Bitmap.CompressFormat.JPEG,68,bytes)) throw new IOException();
                    }
                    link.send(bytes.toByteArray());
                } catch(Exception | OutOfMemoryError error) {
                    activity.runOnUiThread(()->{if(valid(token)) setStatus("Transfer failed. Enable Receive photo and retry.");});
                } finally {
                    if(result!=null && !result.isRecycled()) result.recycle();
                    if(!photo.isRecycled()) photo.recycle();
                }
            },"Wallpaper-send").start();
        });
    }
}
