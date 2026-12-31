package com.google.android.projection.protocol;

import android.util.Log;
import android.content.Context;
import android.media.AudioTrack;
import android.media.AudioFormat;
import android.media.AudioManager;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * JNI facade for the native AudioSink in libautoreceiver_jni.so.
 * Bounded PCM16 playback via public AudioTrack; hardware routing requires validation.
 */
public final class AudioSink {
    private static final String TAG = "RDX.AUDIO";

    @SuppressWarnings("unused") // set by native code
    private long mNativeAudioSink;
    private volatile boolean created, stopping, focusAllowed=true;
    private volatile boolean focusHeld;
    private volatile boolean focusRequesting;
    private volatile boolean focusSuspended;
    private long nextFocusAttempt;
    private int sampleRate, channels, audioType;
    /** T85: Android stream for playback. Guidance may use Honda's STREAM_NAVIGATION (10), as the stock app does, for its own volume. */
    private volatile int streamType=AudioManager.STREAM_MUSIC;
    public void streamType(int type){streamType=type;}
    /** Told when guidance starts and when it has finished playing: the car swaps its volume preset at both moments. */
    private volatile Runnable promptObserver;
    public void promptObserver(Runnable r){promptObserver=r;}
    private void promptEdge(){Runnable r=promptObserver;if(r!=null)r.run();}
    /** T394 warm-up mask: play silently (volume 0) while the start-up logo is shown, then restore. The track keeps
     *  draining so no backlog builds (unlike a pause), so when it clears audio is already live. Focus ducking is left
     *  alone: volume is only touched here on a mask change and once when a track is built during the mask. */
    private volatile boolean maskMuted;
    public void maskMuted(boolean muted){
        maskMuted=muted;
        AudioTrack track=player;
        try{ if(track!=null) track.setStereoVolume(muted?0f:1f, muted?0f:1f); }catch(IllegalStateException ignored){}
    }
    private volatile int activeSession=-1, stoppedSession=Integer.MIN_VALUE;
    /** Guidance session whose already-received audio is still playing out after the phone said stop. */
    private volatile int drainingSession=Integer.MIN_VALUE;
    private AudioManager manager;
    private volatile AudioTrack player;
    private Thread worker;
    private long received, played, dropped;
    private long lastArrivalMs; // T250: music arrival gaps
    /** T270: media (not guidance) waits for this much audio before starting, and again after the queue runs dry. */
    public static final long PREBUFFER_MS = 0, PREBUFFER_MAX_WAIT_MS = 2500; // T280: cushion off (added ~1.5 s delay, did not stop blips)
    /** Guidance (navigation, message alerts) starts with this much audio queued. Alerts arrive in real time over
     *  Wi-Fi: starting on the first packet left the track empty between packets, heard as crackling. */
    public static final long GUIDANCE_START_MS = 200, GUIDANCE_START_MAX_WAIT_MS = 400;
    private int guidanceStarted = Integer.MIN_VALUE; // worker thread only
    private long guidanceSince;
    private boolean primed;
    private long primeSince;
    /** T370: at a media session's playback start, drop any audio backlog beyond this so playback begins near-live
     *  instead of ~1-2 s behind. The phone bursts its buffered audio on connect, and audio also queues while the
     *  AudioTrack is being built, so without this the music plays late until something flushes it — which is why a
     *  manual pause/resume (frames.clear + track.flush) fixes it. This trims only ONCE per session start; the
     *  steady-state Wi-Fi burst tolerance (the 64-frame queue) is unchanged. Every queued frame was already ACKed
     *  on arrival, so dropping it here never stalls the phone's flow control. ~0.5 s keeps a small cushion. */
    public static final long AUDIO_START_TRIM_MS = 500;
    /** The media session whose start backlog has already been trimmed (so it happens once per session). */
    private volatile int syncedSession = Integer.MIN_VALUE;
    /** T370 r2: bumped on every focus release / full stop. The start-trim captures it and aborts if it changes
     *  mid-flight, so a pause/resume that reuses the SAME session id can never make the trim discard freshly
     *  resumed audio or lose its re-trim (Codex T370 r2). */
    private final java.util.concurrent.atomic.AtomicInteger audioGeneration = new java.util.concurrent.atomic.AtomicInteger();
    /** T380: the ~1-2 s start-up delay is NOT our software queue (which stays near-empty — writes drain into the
     *  AudioTrack fast) but latency buffered DOWNSTREAM of our writes (the track buffer plus the mixer/HAL/
     *  hardware pipeline), which only a flush clears — why a manual pause/resume fixes it but the T370 queue-trim
     *  did not. Fix: once per fresh playback period (audioGeneration), after the track has actually PLAYED
     *  AUDIO_RESYNC_DELAY_MS (measured by the playback head, which is frozen while paused), one automatic
     *  pause+flush+play — exactly the manual pause/resume, which is known to work. The head threshold is only the
     *  TRIGGER clock, not a latency estimate; getTimestamp presentation latency is logged separately for
     *  diagnostics (vendor HAL semantics unproven, so the fix does not depend on it). AUDIO_LATENCY logs
     *  presentation + track-occupancy + queue + played so a drive log shows where the delay lives and if it holds. */
    public static final long AUDIO_RESYNC_DELAY_MS = 1200, AUDIO_LATENCY_LOG_MS = 500;
    private long framesSinceFlush;      // PCM frames written since the track was last (re)started/flushed; diagnostic only
    private long lastLatencyLogMs;      // throttles the latency measurement/log
    // T380: the resync TRIGGER is the hardware playback head (frames actually PLAYED since the last flush/start),
    // not a wall-clock timer. The head is frozen while paused and reset to 0 by flush(), so AUDIO_RESYNC_DELAY_MS
    // of real playback can never accumulate during a pause — which structurally removes every "arm while paused"
    // race (Codex T380 r3/r4). We only remember which generation already resynced, so it fires once per fresh
    // playback period (generation bumps on release/full-stop, not on a song change). Worker-thread only.
    private int resyncFiredGen = -1;    // the generation already resynced
    private final android.media.AudioTimestamp audioTs = new android.media.AudioTimestamp();
    /** Pure, host-tested: milliseconds of PCM in the given byte count. */
    public static long pcmMs(long bytes, int sampleRate, int channels) { long perSec = (long) sampleRate * channels * 2; return perSec <= 0 ? 0 : bytes * 1000 / perSec; }
    private long queuedMs() { long b = 0; for (Frame f : frames) b += f.data.length; return pcmMs(b, sampleRate, channels); }
    /** T380 diagnostic: true buffered latency = frames written minus frames actually PRESENTED at the speaker.
     *  getTimestamp reports framePosition presented AT nanoTime, so we advance it to now; unlike
     *  getPlaybackHeadPosition (server-consumed only). -1 if the HAL can't report it or the value looks like a
     *  32-bit frame-counter wrap (both counters wrap ~every 24 h — bogus only on a marathon drive, and this is a
     *  log, not a decision). */
    private long presentationLatencyMs() {
        AudioTrack p = player;
        if (p == null || sampleRate <= 0) return -1;
        try {
            if (p.getTimestamp(audioTs)) {
                long presentedNow = audioTs.framePosition + (System.nanoTime() - audioTs.nanoTime) * sampleRate / 1000000000L;
                long lat = framesSinceFlush - presentedNow;
                if (lat < 0 || lat > (long) sampleRate * 10) return -1; // negative or >10 s: counter wrap / not meaningful
                return lat * 1000L / sampleRate;
            }
        } catch (IllegalStateException ignored) { }
        return -1;
    }
    public interface FocusObserver { void changed(int androidChange); }
    private FocusObserver focusObserver;
    public void focusObserver(FocusObserver observer) { focusObserver=observer; }
    public int requestProtocolFocus(int request) {
        int gain=AudioFocusPolicy.gain(request);
        if(gain==0){
            focusSuspended=true;focusAllowed=false;focusHeld=false;frames.clear();primed=false;primeSince=0;syncedSession=Integer.MIN_VALUE;audioGeneration.incrementAndGet();framesSinceFlush=0; // T370 re-trim; T380 generation bump (above) re-arms the resync
            AudioTrack track=player;try{if(track!=null){track.pause();track.flush();}}catch(IllegalStateException ignored){}
            if(manager!=null)manager.abandonAudioFocus(focus);
            Log.i(TAG,"AUDIO_FOCUS_REQUEST id="+serviceId+" request="+request+" releaseOrUnsupported=true");
            return 3;
        }
        boolean granted=manager!=null && manager.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,gain)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        focusAllowed=granted;focusHeld=granted;focusSuspended=!granted;
        Log.i(TAG,"AUDIO_FOCUS_REQUEST id="+serviceId+" request="+request+" granted="+granted);
        return AudioFocusPolicy.reply(request,granted);
    }
    // T220: 64 frames (~2.5 s of media): Wi-Fi delivers audio in bursts; 16 overflowed (T210: 32 media packets dropped).
    private final ArrayBlockingQueue<Frame> frames=new ArrayBlockingQueue<Frame>(64);
    private static final class Frame {
        final int session; final byte[] data;
        Frame(int session,byte[] data){this.session=session;this.data=data;}
    }
    private final AudioManager.OnAudioFocusChangeListener focus=new AudioManager.OnAudioFocusChangeListener(){
        public void onAudioFocusChange(int change){
            focusAllowed=change==AudioManager.AUDIOFOCUS_GAIN || change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
            if(change==AudioManager.AUDIOFOCUS_LOSS){focusHeld=false;focusSuspended=true;}
            if(change==AudioManager.AUDIOFOCUS_GAIN){focusHeld=true;focusSuspended=false;}
            AudioTrack track=player;
            try { if(track!=null){if(!focusAllowed)track.pause();else track.setStereoVolume(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK?0.25f:1f,change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK?0.25f:1f);} } catch(IllegalStateException ignored){}
            Log.i(TAG,"AUDIO_FOCUS id="+serviceId+" change="+change);
            if(focusObserver!=null && !stopping)focusObserver.changed(change);
        }
    };
    public void context(Context context){manager=(AudioManager)context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);}
    private int serviceId;

    private native int nativeInit(int i, long j) throws IllegalStateException;
    private native void nativeAddSupportedConfiguration(int i, int i2, int i3);
    private native void nativeSetAudioType(int i);
    private native void nativeSetCodecType(int i);
    private native void nativeSetMaxUnackedFrames(int i);
    private native void nativeAckFrames(int i, int i2);
    private native void nativeShutdown();

    /** T290 stutter fix: media max unacked frames, set by the session before the sinks are created (16 = unchanged). */
    public static volatile int mediaMaxUnacked = 16;
    public void initialize(int serviceId, long receiverHandle,
                           int samplingRate, int bits, int channels,
                           int audioType, int codecType) {
        this.serviceId = serviceId;
        if(bits!=16 || channels<1 || channels>2 || codecType!=1)throw new IllegalArgumentException("Only PCM16 mono/stereo supported");
        this.sampleRate=samplingRate;this.channels=channels;this.audioType=audioType;
        if (nativeInit(serviceId, receiverHandle) != 0) {
            throw new IllegalStateException("AudioSink nativeInit rejected id=" + serviceId);
        }
        created = true;
        int unacked = audioType != 1 ? mediaMaxUnacked : 16; // guidance unchanged
        nativeSetMaxUnackedFrames(unacked);
        nativeAddSupportedConfiguration(samplingRate, bits, channels);
        nativeSetAudioType(audioType);
        nativeSetCodecType(codecType);
        worker=new Thread(new Runnable(){public void run(){playLoop();}},"RDX-audio-"+serviceId);
        worker.start();
        Log.i(TAG, "AudioSink initialized id=" + serviceId
            + " " + samplingRate + "/" + bits + "/" + channels
            + " type=" + audioType + " codec=" + codecType + " maxUnacked=" + unacked);
    }

    public long handle() { return mNativeAudioSink; }

    /** True while this sink holds Android focus or is still playing out a stopped guidance session. */
    public boolean holdsFocus() { return focusHeld || focusRequesting || drainingSession!=Integer.MIN_VALUE; }

    /** True when the playback worker is not running (never started, or joined). */
    public boolean workerStopped() { return worker==null || !worker.isAlive(); }

    public void destroy() {
        if (created) {
            created = false;
            stopping=true;frames.clear();
            AudioTrack track=player;
            try{if(track!=null)track.pause();}catch(IllegalStateException ignored){}
            if(worker!=null){worker.interrupt();try{worker.join(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
            if(worker!=null && worker.isAlive())Log.e(TAG,"AUDIO_WORKER_NOT_STOPPED id="+serviceId);
            nativeShutdown();
            Log.i(TAG, "AudioSink destroyed id=" + serviceId);
        }
    }

    @SuppressWarnings("unused") // called by native code
    public void dataAvailableCallback(int sessionId, long timestamp, byte[] data) {
        if(!created)return;
        try{
            received++;
            long nowMs=android.os.SystemClock.uptimeMillis();
            if(serviceId==4 && lastArrivalMs>0 && nowMs-lastArrivalMs>=500 && !stopping) Log.i(TAG,"T250_PCM_GAP id="+serviceId+" ms="+(nowMs-lastArrivalMs)+" queued="+frames.size()); // starvation evidence
            lastArrivalMs=nowMs;
            if(stopping){dropped++;return;}
            if(sessionId==stoppedSession){dropped++;return;}
            if(activeSession!=sessionId)focusSuspended=false;
            activeSession=sessionId;
            if(!frames.offer(new Frame(sessionId,PcmFrames.copy(data,channels))))dropped++;
            if(received==1 || received%250==0)Log.i(TAG,"PCM id="+serviceId+" received="+received+" playedBytes="+played+" dropped="+dropped);
        }catch(IllegalArgumentException e){dropped++;Log.w(TAG,"PCM rejected id="+serviceId+": "+e.getMessage());}
        finally{if(created)nativeAckFrames(sessionId,1);}
    }

    @SuppressWarnings("unused")
    public int codecConfigCallback(byte[] data) {
        Log.i(TAG, "Audio codec config id=" + serviceId + " len=" + data.length);
        return 0;
    }

    @SuppressWarnings("unused")
    public int setupCallback(int mediaCodecType) {
        Log.i(TAG, "Audio setup id=" + serviceId + " codec=" + mediaCodecType);
        return 0;
    }

    @SuppressWarnings("unused")
    public void playbackStartCallback(int sessionId) {
        stoppedSession=Integer.MIN_VALUE;activeSession=sessionId;focusSuspended=false;
        if(drainingSession==sessionId)drainingSession=Integer.MIN_VALUE;
        if(audioType==1)promptEdge();
        Log.i(TAG, "Audio playback start id=" + serviceId + " session=" + sessionId);
    }

    @SuppressWarnings("unused")
    public void playbackStopCallback(int sessionId) {
        if(audioType==1 && sessionId==activeSession && !stopping){
            // The phone sends guidance faster than real time and says stop when sending ends.
            // Keep queued frames and the track buffer; the play loop releases focus once drained.
            stoppedSession=sessionId;drainingSession=sessionId;activeSession=-1;
            Log.i(TAG, "Audio playback stop id=" + serviceId + " session=" + sessionId + " draining=" + frames.size());
            return;
        }
        stoppedSession=sessionId;activeSession=-1;frames.clear();primed=false;primeSince=0;syncedSession=Integer.MIN_VALUE;audioGeneration.incrementAndGet();framesSinceFlush=0; // T370 re-trim; T380 generation bump (above) re-arms the resync
        focusHeld=false;focusAllowed=false;
        if(manager!=null)manager.abandonAudioFocus(focus);
        AudioTrack track=player;try{if(track!=null){track.pause();track.flush();}}catch(IllegalStateException ignored){}
        Log.i(TAG, "Audio playback stop id=" + serviceId + " session=" + sessionId);
    }

    /** Queue empty after a guidance stop: let the track play its buffer out, then give focus back. */
    private void finishDrain(){
        int session=drainingSession;drainingSession=Integer.MIN_VALUE;guidanceStarted=Integer.MIN_VALUE;
        AudioTrack track=player;try{if(track!=null)track.stop();}catch(IllegalStateException ignored){}
        focusHeld=false;focusAllowed=false;
        if(manager!=null)manager.abandonAudioFocus(focus);
        promptEdge();
        Log.i(TAG,"Audio guidance drained id="+serviceId+" session="+session+" playedBytes="+played);
    }

    private long gapWallMs, gapHeadMs; // worker thread only
    private int gapGen = -1;

    private void playLoop(){
        // Audio must not wait behind maps and menus when the processor is full.
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);}catch(RuntimeException e){Log.w(TAG,"AUDIO_PRIORITY_REFUSED id="+serviceId);}
        try{
            while(!stopping){
                if(PREBUFFER_MS>0 && audioType!=1 && !primed){
                    long now=android.os.SystemClock.uptimeMillis();
                    if(frames.isEmpty()){primeSince=0;Thread.sleep(20);continue;} // waiting for audio is not buffering (CODEX-T270)
                    if(primeSince==0)primeSince=now;
                    long q=queuedMs();
                    if(q<PREBUFFER_MS && now-primeSince<PREBUFFER_MAX_WAIT_MS){Thread.sleep(20);continue;}
                    primed=true;
                    Log.i(TAG,"T270_PREBUFFERED id="+serviceId+" queuedMs="+q+" waitedMs="+(now-primeSince));
                }
                if(audioType==1){
                    Frame head=frames.peek();
                    if(head!=null && head.session!=guidanceStarted){
                        long now=android.os.SystemClock.uptimeMillis();
                        if(guidanceSince==0)guidanceSince=now;
                        // The phone may already have said stop: then everything it sent is here.
                        if(head.session==activeSession && queuedMs()<GUIDANCE_START_MS && now-guidanceSince<GUIDANCE_START_MAX_WAIT_MS){Thread.sleep(10);continue;}
                        guidanceStarted=head.session;guidanceSince=0;
                    }
                }
                final Frame frame=frames.poll(100,TimeUnit.MILLISECONDS);
                if(frame==null){
                    if(drainingSession!=Integer.MIN_VALUE && activeSession==-1)finishDrain();
                    if(PREBUFFER_MS>0 && audioType!=1 && primed){primed=false;primeSince=0;} // ran dry: build the cushion again before resuming
                    continue;
                }
                if(frame.session!=activeSession && frame.session!=drainingSession){dropped++;continue;}
                if(focusSuspended){dropped++;continue;}
                if(manager!=null && !focusHeld){
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(now<nextFocusAttempt){dropped++;continue;}
                    nextFocusAttempt=now+1000;
                    focusRequesting=true; // the other sink's focus callback may arrive before this returns
                    try{
                        focusAllowed=manager.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,audioType==1?AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK:AudioManager.AUDIOFOCUS_GAIN)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                        focusHeld=focusAllowed;
                    }finally{focusRequesting=false;}
                }
                if(player==null){
                    if(!focusAllowed){dropped++;continue;}
                    int mask=channels==2?AudioFormat.CHANNEL_OUT_STEREO:AudioFormat.CHANNEL_OUT_MONO;
                    int minimum=AudioTrack.getMinBufferSize(sampleRate,mask,AudioFormat.ENCODING_PCM_16BIT);
                    if(minimum<=0)throw new IllegalStateException("Unsupported AudioTrack format");
                    int bytes=Math.max(minimum,sampleRate*channels*2/2); // T220: 0.5 s playback buffer (was 0.2 s) rides out Wi-Fi gaps
                    player=new AudioTrack(streamType,sampleRate,mask,AudioFormat.ENCODING_PCM_16BIT,bytes,AudioTrack.MODE_STREAM);
                    if(player.getState()!=AudioTrack.STATE_INITIALIZED && streamType!=AudioManager.STREAM_MUSIC){
                        // T85: the navigation stream was refused; play on the music stream as before.
                        Log.w(TAG,"AUDIO_TRACK_STREAM_FALLBACK id="+serviceId+" stream="+streamType);
                        player.release();streamType=AudioManager.STREAM_MUSIC;
                        player=new AudioTrack(streamType,sampleRate,mask,AudioFormat.ENCODING_PCM_16BIT,bytes,AudioTrack.MODE_STREAM);
                    }
                    if(player.getState()!=AudioTrack.STATE_INITIALIZED)throw new IllegalStateException("AudioTrack initialization failed");
                    framesSinceFlush=0; // a fresh track starts at playback-head 0
                    if(maskMuted){try{player.setStereoVolume(0f,0f);}catch(IllegalStateException ignored){}} // T394: a track built during the warm-up mask starts silent
                    Log.i(TAG,"AUDIO_TRACK_READY id="+serviceId+" session="+player.getAudioSessionId()+" stream="+streamType
                        +" minBuf="+minimum+" buf="+bytes+" bufMs="+pcmMs(bytes,sampleRate,channels)); // T380: how deep the hardware buffer is
                }
                // T370: once per media session, now the track is built (so the ~0.8 s construction backlog has
                // accumulated) and we are about to play, jump to live: discard this stale frame and the backlog
                // behind it so music starts near-live instead of ~1-2 s behind (the resync a manual pause/resume
                // does). Keyed to frame.session and draining only SAME-session frames via peek-then-remove, so a
                // concurrent stop/start can never make it discard a newer session's live audio (Codex T370 P1/P2).
                // Each frame is ACKed by its own arrival callback regardless of play/discard, so no flow stall.
                if(audioType!=1 && syncedSession!=frame.session){
                    int gen=audioGeneration.get();
                    boolean trimmed=false;
                    if(queuedMs()>AUDIO_START_TRIM_MS){
                        int n=0;
                        for(int guard=0; guard<256 && queuedMs()>AUDIO_START_TRIM_MS; guard++){
                            Frame head=frames.peek();
                            // Re-check the generation RIGHT BEFORE removing (not just in the loop head): a frame is
                            // only ever enqueued AFTER a release has bumped the generation, so if a release raced us
                            // `head` is fresh new-generation audio and must not be dropped (Codex T370 r3 P2a).
                            if(head==null || head.session!=frame.session || audioGeneration.get()!=gen || !frames.remove(head)) break;
                            dropped++; n++;
                        }
                        trimmed=true;
                        Log.i(TAG,"T370_AUDIO_START_TRIM id="+serviceId+" droppedFrames="+(n+1)+" keptMs="+queuedMs());
                    }
                    if(audioGeneration.get()!=gen){ dropped++; continue; } // a release/stop raced us: drop the now-stale frame and let the new generation re-trim (do NOT mark synced)
                    syncedSession=frame.session;
                    // Re-check after the assignment: release always writes syncedSession=MIN before bumping the
                    // generation, so if a release landed on our assignment, restore the reset so the new generation
                    // still re-trims (Codex T370 r3 P2b).
                    if(audioGeneration.get()!=gen){ syncedSession=Integer.MIN_VALUE; dropped++; continue; }
                    if(trimmed){ dropped++; continue; } // this frame is the stale polled one; discard it, the next poll is near-live
                }
                if(!focusAllowed){dropped++;continue;}
                player.play();
                final int frameBytes=channels*2;
                boolean complete=PcmFrames.write(new PcmFrames.Writer(){public int write(byte[] data,int offset,int count){
                    if(stopping || !focusAllowed || (frame.session!=activeSession && frame.session!=drainingSession))return -1;
                    int written=player.write(data,offset,count);if(written>0){played+=written;framesSinceFlush+=written/frameBytes;}return written;
                }},frame.data);
                if(!complete){dropped++;Log.w(TAG,"PCM write incomplete id="+serviceId);}
                // T380: one automatic pause/resume per fresh playback period, once the track has actually PLAYED
                // AUDIO_RESYNC_DELAY_MS, to drop the start-up delay buffered downstream of our writes (what the user
                // does manually today). The trigger is the hardware playback head — frozen while paused, reset by
                // flush — so it can't accumulate during a pause: no "arm while paused" race (Codex T380 r3/r4).
                if(audioType!=1 && player!=null && !stopping){
                    int gen=audioGeneration.get();
                    long head; try { head=player.getPlaybackHeadPosition() & 0xFFFFFFFFL; } catch(IllegalStateException e){ head=0; } // frames PLAYED since last flush/start
                    long nowMs=android.os.SystemClock.uptimeMillis();
                    if(nowMs-lastLatencyLogMs>=AUDIO_LATENCY_LOG_MS){
                        lastLatencyLogMs=nowMs;
                        long trackMs=(sampleRate>0 && framesSinceFlush>head)?(framesSinceFlush-head)*1000L/sampleRate:0;
                        long playedMs=sampleRate>0?head*1000L/sampleRate:0;
                        Log.i(TAG,"AUDIO_LATENCY id="+serviceId+" presMs="+presentationLatencyMs()+" trackMs="+trackMs+" queuedMs="+queuedMs()+" playedMs="+playedMs+" resyncedGen="+resyncFiredGen);
                        long lost=gapGen==gen && gapHeadMs>0 ? PcmFrames.lostMs(nowMs-gapWallMs,playedMs-gapHeadMs) : 0;
                        if(lost>0)Log.i(TAG,"AUDIO_UNDERRUN id="+serviceId+" lostMs="+lost+" trackMs="+trackMs+" queuedMs="+queuedMs());
                        gapWallMs=nowMs;gapHeadMs=playedMs;gapGen=gen;
                    }
                    if(resyncFiredGen!=gen && sampleRate>0 && head>=(long)sampleRate*AUDIO_RESYNC_DELAY_MS/1000
                            && focusAllowed && frame.session==activeSession && !stopping){
                        resyncFiredGen=gen; // latch first so a caught exception cannot re-loop every write
                        if(audioGeneration.get()==gen){ // re-check: nothing bumped the generation (release/stop) since we read head
                            try{ player.pause(); player.flush(); player.play(); framesSinceFlush=0; gapGen=-1;
                                Log.i(TAG,"T380_AUDIO_RESYNC id="+serviceId+" afterPlayedMs="+(sampleRate>0?head*1000L/sampleRate:0)); }
                            catch(IllegalStateException e){ Log.w(TAG,"T380_AUDIO_RESYNC_SKIPPED id="+serviceId+": "+e); }
                        }
                    }
                }
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception e){Log.e(TAG,"AUDIO_PLAYBACK_FAILED id="+serviceId+": "+e);}
        finally{
            stopping=true;frames.clear();
            AudioTrack track=player;player=null;
            if(track!=null){try{track.stop();}catch(IllegalStateException ignored){}track.release();}
            if(manager!=null)manager.abandonAudioFocus(focus);
            Log.i(TAG,"AUDIO_SUMMARY id="+serviceId+" received="+received+" playedBytes="+played+" dropped="+dropped);
        }
    }
}
