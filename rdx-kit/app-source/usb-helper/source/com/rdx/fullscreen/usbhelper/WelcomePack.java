package com.rdx.fullscreen.usbhelper;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;

/**
 * A welcome animation sent by the phone, so a new car needs no vehicle update.
 * Layout: "HKW1", signature length (2), signature, then the signed part: id, revision, style, greeting and exit times,
 * text center, top and width, and the MP4. Built by tools/pack-welcome.py. Only packs signed with the phone app's key are saved.
 */
final class WelcomePack {
    static final int LIMIT = 2 * 1024 * 1024;
    private static final int MAGIC = 0x484B5731;
    /** Public half of the key that signs the phone app. */
    private static final String MODULUS = "A436CCCC1484ECAD2DF1DCFE032A8C02850812E5795F905107B3DD3CF776D4338DB033EA4992CC8BA5278C73E7D9069AA9BAD388B634F1CFCF9AE373EC7C50C555A9B9BAA8CE06A990EF77F992832F681EC4E174A14A19FF68B7C7079151360704550A2AE09C288F652A02568EF9C4F34A4D2076FF9EAE56270957EE5D3212CF49C87603317002BB7C0A3E7B049B0CBF03E1C2BA04A4D66C23A3BCA259A6D7BEBF8AAB5804A36F179A9C908D4C0D5FED9C3746159E05391A8B7C27750ED6E3FE0EC186EF7A18BDCE23E7F367072F5391A3C258C861908AC0368DEB655F3B5919D565C104256956A39AE9844FB469ADD2E8B18942C5D1C2E8DEC9F384C8EE0709";

    final String id;
    final int revision, style, greetingAt, leaveAt, centerX, textTop, textWidth;
    /** Where the MP4 starts in the file. */
    final int videoAt;

    private WelcomePack(DataInputStream in, int bodyAt) throws IOException {
        int before = in.available();
        id = in.readUTF();
        revision = in.readInt();
        style = in.readUnsignedByte();
        greetingAt = in.readUnsignedShort();
        leaveAt = in.readUnsignedShort();
        centerX = in.readUnsignedShort();
        textTop = in.readUnsignedShort();
        textWidth = in.readUnsignedShort();
        videoAt = bodyAt + before - in.available();
        if (!id.matches("[a-z0-9_-]{1,24}") || style < CockpitLogic.WELCOME_PRECISION || style > CockpitLogic.WELCOME_SPORT
                || leaveAt < 500 || leaveAt > 9000 || greetingAt > leaveAt || textWidth < 200 || textWidth > 1880 || textTop > 600
                || centerX < textWidth / 2 || centerX + textWidth / 2 > 1920) throw new IOException("bad values");
    }

    private static int bodyAt(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) throw new IOException("not a pack");
        int size = in.readUnsignedShort();
        if (size < 64 || size > 1024) throw new IOException("bad signature");
        return size;
    }

    /** Reads the values of an already saved pack from its first bytes. */
    static WelcomePack header(byte[] start) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(start));
        int size = bodyAt(in);
        in.readFully(new byte[size]);
        return new WelcomePack(in, 6 + size);
    }

    /** Checks the signature and that an MP4 follows. Anything else throws. */
    static WelcomePack verified(byte[] data) throws IOException, GeneralSecurityException {
        if (data == null || data.length > LIMIT) throw new IOException("size");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        byte[] signature = new byte[bodyAt(in)];
        in.readFully(signature);
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(
            new RSAPublicKeySpec(new BigInteger(MODULUS, 16), BigInteger.valueOf(65537)));
        Signature check = Signature.getInstance("SHA256withRSA");
        check.initVerify(key);
        check.update("HKWELCOME".getBytes("US-ASCII"));
        check.update(data, 6 + signature.length, data.length - 6 - signature.length);
        if (!check.verify(signature)) throw new IOException("signature");
        WelcomePack pack = header(data);
        int at = pack.videoAt;
        if (data.length < at + 1024 || data[at + 4] != 'f' || data[at + 5] != 't' || data[at + 6] != 'y' || data[at + 7] != 'p')
            throw new IOException("no video");
        return pack;
    }
}
