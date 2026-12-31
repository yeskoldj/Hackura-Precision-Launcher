package com.ysk.hackuracast;
public final class PhoneCheck {
    public static String request(String key,String id,String cmd) throws Exception {
        return CommunityWire.seal(key,"request/"+id,cmd);
    }
    public static String read(String key,String id,String box) throws Exception {
        return CommunityWire.open(key,"result/"+id,box);
    }
}
