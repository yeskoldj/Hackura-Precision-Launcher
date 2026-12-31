package com.rdx.fullscreen.usbhelper;
public final class InputEvents {
    private InputEvents() {}
    public static int hoverAction(int action) { return action==9?0:action==7?2:action==10?1:-1; }
    public static int keyCode(int code) {
        switch(code) {
            case 66: return 23;
            case 146: return 93; // PAGE_DOWN; consume raw key so no framework fallback is needed.
            case 148: return 122; // MOVE_HOME
            case 150: return 123; // MOVE_END
            case 152: return 92; // PAGE_UP
            default: return code;
        }
    }
    public static boolean key(int code) {
        int mapped=keyCode(code);
        for(int supported:supportedKeyCodes())if(mapped==supported)return true;
        return false;
    }
    public static int[] supportedKeyCodes() { return new int[]{3,4,23,84,85,87,88,92,93,122,123,126,127}; } // T80: play/pause (85/126/127) like stock, for the Honda audio source; 84 (SEARCH) is the stock assistant key; 3 (HOME) for split-screen dashboard
    public interface KeyConsumer { void send(int mappedCode,boolean down); }
    /** True means the overlay must consume this event, preventing synthetic fallback. */
    public static boolean dispatchKey(int rawCode,int action,KeyConsumer consumer) {
        if(consumer==null || rawCode==3 || !key(rawCode) || (action!=0 && action!=1))return false;
        if(rawCode==146)return true; // Down motion probe: consume both phases without an extra key pulse.
        consumer.send(keyCode(rawCode),action==0);
        return true;
    }
    /**
     * T100: one press, one skip. With the Honda audio source selected, a console seek press reaches the phone twice:
     * from our key path and from Honda's MediaSession onSkipTo*. A repeat of the same track key inside WINDOW_MS is
     * dropped together with one release, so down/up stay balanced whichever route comes first.
     */
    public static final class SkipGate {
        public static final long WINDOW_MS=500;
        private final long[] at={Long.MIN_VALUE/2,Long.MIN_VALUE/2}; // per key: a release is only ever dropped for its own key
        private final int[] dropUps=new int[2];
        public synchronized boolean pass(int code,boolean down,long nowMs) {
            if(code!=87 && code!=88)return true;
            int k=code-87;
            if(down) {
                if(nowMs-at[k]<WINDOW_MS){dropUps[k]++;return false;}
                at[k]=nowMs;
                return true;
            }
            if(dropUps[k]>0){dropUps[k]--;return false;}
            return true;
        }
        /** New session: nothing carries over. */
        public synchronized void reset() { at[0]=at[1]=Long.MIN_VALUE/2; dropUps[0]=dropUps[1]=0; }
    }
    /**
     * T105: decides when Honda's voice session is taken over. Its first active state fires once; the states that
     * follow do not. Armed again by NOT_ACTIVE after a short pause; LATCH_MS only covers a NOT_ACTIVE that never comes.
     */
    public static final class TalkGate {
        public static final long LATCH_MS=30000, REARM_MS=800;
        private long until;
        public synchronized boolean onState(String state,long nowMs) {
            if("NOT_ACTIVE".equals(state)){until=Math.min(until,nowMs+REARM_MS);return false;}
            boolean active="ACTIVE".equals(state)||"LISTENING".equals(state)||"PROMPTING_USER".equals(state)||"PROCESSING".equals(state);
            if(!active||nowMs<until)return false;
            until=nowMs+LATCH_MS;
            return true;
        }
    }
    /** T110: holding console skip-forward (Honda seekUp, or media next) at least NIGHT_HOLD_MS switches map colours. */
    public static final long NIGHT_HOLD_MS=1000;
    public static boolean isNightHold(int code,int scan,long heldMs) {
        return heldMs>=NIGHT_HOLD_MS && ((code==139 && scan==67) || code==87);
    }
    /** T130: Siri's NOT_ACTIVE is a talk-button hold when Honda's voice was quiet for QUIET_MS and we did not just fire. */
    public static final long TALK_QUIET_MS=3000, TALK_REFIRE_MS=2000, TALK_AFTER_CALL_MS=10000;
    public static boolean isTalkHold(long nowMs,long lastHondaVoiceMs,long lastFireMs,long lastCallMs) {
        return nowMs-lastHondaVoiceMs>=TALK_QUIET_MS && nowMs-lastFireMs>=TALK_REFIRE_MS && nowMs-lastCallMs>=TALK_AFTER_CALL_MS;
    }
    /** T180: media focus bookkeeping towards the phone (GAL states: 1 gain, 2 transient gain, 3 loss, 4 duck, 5 transient loss). */
    static final class MediaFocus {
        /** No assistant within this long after the restore: send it anyway. */
        static final long OWED_TIMEOUT_MS = 12000;
        static boolean isLoss(int galState) { return galState == 3 || galState == 4 || galState == 5; }
        /** An internal restore is owed to the phone only when the phone still thinks music lost the car. */
        static boolean restoreOwed(boolean phoneMediaLost) { return phoneMediaLost; }
        static final long RETRY_MS = 2000, OWED_GIVE_UP_MS = 120000;
        /** Why the owed restore must wait (null = send now): the assistant is still on, a prompt is playing, or music lacks the car's focus. */
        static String waitReason(boolean assistantActive, boolean guidancePlaying, boolean mediaLacksFocus) {
            if (assistantActive) return "assistant";
            if (guidancePlaying) return "guidance";
            if (mediaLacksFocus) return "no-car-focus";
            return null;
        }
    }

    /** T150: AA is visibly frozen when no frame arrived for STUCK_MS while it is showing and not handed to the car on purpose. */
    public static final long STUCK_MS=8000;
    /** The phone answers a ping every second. While it does, a still picture is just a still map (parked car). */
    public static final long LINK_SILENT_MS=4000;
    public static boolean isStillPicture(long nowMs,long lastFrameMs,boolean minimized,boolean nativeFocus) {
        return !minimized && !nativeFocus && lastFrameMs>0 && nowMs-lastFrameMs>=STUCK_MS;
    }
    public static boolean isStuckScreen(long nowMs,long lastFrameMs,long lastPingMs,boolean minimized,boolean nativeFocus) {
        return isStillPicture(nowMs,lastFrameMs,minimized,nativeFocus) && nowMs-lastPingMs>=LINK_SILENT_MS;
    }
    /** T350 Wi-Fi disconnect: the read timeout (ms) set on the AA TCP socket (see AaSessionService.tcpPipe). A dropped
     *  phone leaves the read blocked forever with no error, freezing the picture; this makes it throw so the session ends
     *  and Honda's screen returns. It bounds each underlying socket read(): a read that returns data starts a fresh
     *  window, so a slow-but-alive link never trips (the car pings ~1/s). The worst stall that still recovered in the car
     *  logs was a ~10.9 s whole-body read (T250: 8549 ms header + 10896 ms body, same session resumed); 20 s clears that
     *  recorded worst case with margin. */
    public static final long LINK_DEAD_MS=20000;
    /** T360 decoder-wedge backstop (see AaSessionService.frame). While the AA video socket is still delivering
     *  frames but the decoder input queue stays FULL and NOTHING renders for this long, the decoder is wedged
     *  (not merely busy — a rendered frame clears the timer). Over Wi-Fi the stuck-screen watch is off and the
     *  socket stays alive, so "recover only" would freeze forever; after this window the session is ended so
     *  Honda's screen returns and AA can be re-entered. Well above any transient OMX.TI stall (the recorded
     *  recoverable one filled the queue within ~3-4 s), and below LINK_DEAD_MS. */
    public static final long DECODER_WEDGE_MS=12000;
    /** Short-press track control: one balanced pair on release, no repeat skips, holds ignored. */
    public static final class MediaButtons {
        private static final int NONE=Integer.MIN_VALUE;
        /** Stock seek starts after 500 ms; a longer hold must not also skip on release. */
        public static final long HOLD_MS=500;
        private int previousDevice=NONE, previousRaw=NONE, nextDevice=NONE, nextRaw=NONE;
        private int mapped(int code,int scan,int source,int device) {
            if(device < -1)return -1;
            if(code==87 || code==88)return code;
            if(source!=257 || device<0)return -1;
            if(code==138 && scan==66)return 88; // Honda seekDown -> Previous.
            if(code==139 && scan==67)return 87; // Honda seekUp -> Next.
            return -1;
        }
        /** Returns 1 sent, 0 consumed without send, -1 not a track key. */
        public int dispatch(int code,int scan,int source,int device,
                int action,int repeat,boolean canceled,long heldMs,KeyConsumer consumer) {
            int key=mapped(code,scan,source,device);
            if(key<0 || consumer==null || (action!=0 && action!=1))return -1;
            if(action==0) {
                // A fresh press always takes ownership, so a lost release cannot block later presses.
                if(repeat==0 && !canceled) {
                    if(key==88){previousDevice=device;previousRaw=code;}
                    else{nextDevice=device;nextRaw=code;}
                }
                return 0;
            }
            int owner=key==88?previousDevice:nextDevice;
            int raw=key==88?previousRaw:nextRaw;
            if(owner==device && raw==code) {
                if(key==88){previousDevice=NONE;previousRaw=NONE;}
                else{nextDevice=NONE;nextRaw=NONE;}
                if(!canceled && heldMs>=0 && heldMs<HOLD_MS){consumer.send(key,true);consumer.send(key,false);return 1;}
            }
            return 0;
        }
        public void reset() { previousDevice=previousRaw=nextDevice=nextRaw=NONE; }
    }
    /** Opt-in test adapter: verified B-zone key signatures, one pair on release. */
    public static final class BZoneSwipe {
        private int bottomDevice=-1, topDevice=-1;
        private int mapped(int code,int scan,int source,int device) {
            if(source!=257 || device<0)return -1;
            if(code==38 && scan==36)return 20;
            if(code==39 && scan==37)return 19;
            return -1;
        }
        /** Matching DOWN is consumed; matching UP emits one balanced AA pair. */
        public boolean dispatch(int code,int scan,int source,int device,
                                int action,int repeat,KeyConsumer consumer) {
            int key=mapped(code,scan,source,device);
            if(consumer==null || key<0 || (action!=0 && action!=1))return false;
            int owner=code==38?bottomDevice:topDevice;
            if(action==0){
                if(repeat==0 && owner<0){
                    if(code==38)bottomDevice=device;else topDevice=device;
                }
                return true;
            }
            if(owner==device){
                if(code==38)bottomDevice=-1;else topDevice=-1;
                consumer.send(key,true);
                consumer.send(key,false);
            }
            return true;
        }
    }
    /** Per-overlay pad contact; suppress only repeated ENTER before EXIT. */
    public static final class HoverContact {
        private boolean active;
        /** Map hover to pad actions, or -1 for unknown/duplicate ENTER. */
        public int action(int hover) {
            int mapped=hoverAction(hover);
            if(mapped==0){
                if(active)return -1;
                active=true;
            } else if(mapped==1){
                active=false;
            }
            return mapped;
        }
    }
    /** Ordinary touch is pad depression; hover remains the independent movement path. */
    public static final class SelectPress {
        private boolean held;
        /** 1 = send select DOWN, 0 = send select UP, -1 = no key transition. */
        public int action(int action) {
            if(action==0 && !held){held=true;return 1;}
            if((action==1 || action==3) && held){held=false;return 0;}
            return -1;
        }
    }
}
