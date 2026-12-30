package com.rdx.fullscreen.usbhelper;

import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One vehicle-local random key, displayed only in the parked launcher.
 * Each response is bound to its purpose and the receiver's current challenge. */
final class CommunityWire {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String HEX = "0123456789abcdef";
    static String random() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return hex(b);
    }
    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(2*b.length);
        for (byte v : b) s.append(HEX.charAt((v>>>4)&15)).append(HEX.charAt(v&15));
        return s.toString();
    }
    private static byte[] bytes(String s) {
        if (s.length()>4096 || (s.length()&1)!=0 || !s.matches("[0-9a-f]+")) throw new IllegalArgumentException();
        byte[] out=new byte[s.length()/2];
        for (int i=0;i<out.length;i++) out[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return out;
    }
    private static Cipher cipher(String key, String purpose, byte[] iv, int mode) throws Exception {
        if (key.length()!=32) throw new IllegalArgumentException();
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode,new SecretKeySpec(bytes(key),"AES"),new GCMParameterSpec(128,iv));
        c.updateAAD(("hackura-community-v1/"+purpose).getBytes("UTF-8"));
        return c;
    }
    static String seal(String key,String purpose,String text) throws Exception {
        byte[] iv=new byte[12];
        RANDOM.nextBytes(iv);
        return hex(iv)+hex(cipher(key,purpose,iv,Cipher.ENCRYPT_MODE).doFinal(text.getBytes("UTF-8")));
    }
    static String open(String key,String purpose,String box) throws Exception {
        if (box.length()<56 || box.length()>4096) throw new IllegalArgumentException();
        return new String(cipher(key,purpose,bytes(box.substring(0,24)),Cipher.DECRYPT_MODE)
            .doFinal(bytes(box.substring(24))),"UTF-8");
    }
}
