package com.ysk.hackuracast;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Cars for the welcome animation that travel inside this app. Vehicles older than MIN_VEHICLE play the RDX they were installed with. */
final class WelcomeCars {
    /** First vehicle version that accepts animations from the phone. */
    static final int MIN_VEHICLE = 21;

    /** Used until the driver picks a car. */
    private static final String DEFAULT = "rdxs";

    static final class Car {
        final String id, name;
        final int revision;
        Car(String id, String name, int revision) { this.id = id; this.name = name; this.revision = revision; }
    }

    static List<Car> list(Context c) {
        List<Car> cars = new ArrayList<Car>();
        try {
            JSONArray all = new JSONArray(new String(read(c, "welcome/cars.json"), "UTF-8"));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                cars.add(new Car(o.getString("id"), o.getString("name"), o.getInt("rev")));
            }
        } catch (Exception ignored) { }
        return cars;
    }

    static Car find(Context c, String id) {
        String wanted = id == null || id.isEmpty() ? DEFAULT : id;
        for (Car car : list(c)) if (car.id.equals(wanted)) return car;
        return null;
    }

    /** The signed pack built by tools/pack-welcome.py. */
    static byte[] pack(Context c, String id, int style) throws IOException { return read(c, "welcome/" + id + "-" + style + ".hkw"); }

    private static byte[] read(Context c, String asset) throws IOException {
        InputStream in = c.getAssets().open(asset);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        } finally { in.close(); }
    }
}
