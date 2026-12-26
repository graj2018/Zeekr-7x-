package com.kooo.evcam.zeekr;

import com.kooo.evcam.alarm.SentryAlerts;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
import com.kooo.evcam.blackbox.BlackBox;
import com.kooo.evcam.button.ButtonAction;
import com.kooo.evcam.button.ButtonActions;
import com.kooo.evcam.camera.CameraKeeper;
import com.kooo.evcam.telemetry.Signal;
import com.kooo.evcam.telemetry.Telemetry;

public final class CabinOverheatGuard {

    private static final String PREFS = "cabin_overheat_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_THRESHOLD_C = "threshold_c";
    private static final String KEY_HOME_LAT = "home_lat";
    private static final String KEY_HOME_LON = "home_lon";
    private static final String KEY_HOME_SET = "home_set";
    private static final String KEY_LAST_ACTIVATED_MS = "last_activated_ms";
    private static final String KEY_MANUAL_OFF_MS = "manual_off_ms";
    private static final String KEY_RUNNING_UNTIL_MS = "running_until_ms";

    public static final int MIN_TEMP_C = 25;
    public static final int MAX_TEMP_C = 50;
    public static final float HOME_RADIUS_METERS = 300f;
    public static final long RUN_DURATION_MS = 15L * 60L * 1000L;
    public static final long MANUAL_OFF_COOLDOWN_MS = 60L * 60L * 1000L;
    public static final int RAPID_COOL_TEMP_C = 28;
    public static final long RAPID_COOL_COOLDOWN_MS = 30L * 60L * 1000L;
    private static final String KEY_RAPID_ENABLED = "rapid_cool_enabled";
    private static final String KEY_LAST_RAPID_MS = "last_rapid_cool_ms";
    private static final String KEY_CLOSE_SUNSHADE = "close_sunshade_on_heat";

    public interface AcController {
        void turnAcOn();
        void turnAcOff();
    }

    private CabinOverheatGuard() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static int getThresholdC(Context ctx) {
        return Math.max(MIN_TEMP_C, Math.min(MAX_TEMP_C, prefs(ctx).getInt(KEY_THRESHOLD_C, 25)));
    }

    public static void setThresholdC(Context ctx, int tempC) {
        int clamped = Math.max(MIN_TEMP_C, Math.min(MAX_TEMP_C, tempC));
        prefs(ctx).edit().putInt(KEY_THRESHOLD_C, clamped).apply();
    }

    public static void saveHomeLocation(Context ctx, double lat, double lon) {
        prefs(ctx).edit()
                .putString(KEY_HOME_LAT, Double.toString(lat))
                .putString(KEY_HOME_LON, Double.toString(lon))
                .putBoolean(KEY_HOME_SET, true)
                .apply();
    }

    public static void clearHomeLocation(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_HOME_SET, false).apply();
    }

    public static boolean isAtHome(Context ctx, Location current) {
        SharedPreferences p = prefs(ctx);
        if (!p.getBoolean(KEY_HOME_SET, false) || current == null) {
            return false;
        }
        double homeLat = Double.parseDouble(p.getString(KEY_HOME_LAT, "0"));
        double homeLon = Double.parseDouble(p.getString(KEY_HOME_LON, "0"));
        float[] out = new float[1];
        Location.distanceBetween(homeLat, homeLon, current.getLatitude(), current.getLongitude(), out);
        return out[0] <= HOME_RADIUS_METERS;
    }

    public static void noteManualAcOff(Context ctx, long nowMs) {
        prefs(ctx).edit()
                .putLong(KEY_MANUAL_OFF_MS, nowMs)
                .putLong(KEY_RUNNING_UNTIL_MS, 0L)
                .apply();
    }

    public static void evaluate(Context ctx, boolean parked, boolean acOn, float cabinTempC,
                                Location currentLocation, long nowMs, AcController ac) {
        if (!isEnabled(ctx) || !parked) {
            return;
        }
        SharedPreferences p = prefs(ctx);
        long runningUntil = p.getLong(KEY_RUNNING_UNTIL_MS, 0L);

        // Stop AC once the 15-minute overheat cycle finishes
        if (runningUntil > 0L && nowMs >= runningUntil) {
            p.edit().putLong(KEY_RUNNING_UNTIL_MS, 0L).apply();
            if (acOn) {
                ac.turnAcOff();
            }
            return;
        }

        // Skip if AC is already on, if we're in the 1-hour manual-off cooldown, or if parked at Home
        if (acOn) {
            return;
        }
        long manualOffAt = p.getLong(KEY_MANUAL_OFF_MS, 0L);
        if (manualOffAt > 0L && (nowMs - manualOffAt) < MANUAL_OFF_COOLDOWN_MS) {
            return;
        }
        if (isAtHome(ctx, currentLocation)) {
            return;
        }
        if (cabinTempC >= getThresholdC(ctx)) {
            p.edit()
                    .putLong(KEY_LAST_ACTIVATED_MS, nowMs)
                    .putLong(KEY_RUNNING_UNTIL_MS, nowMs + RUN_DURATION_MS)
                    .apply();
            ac.turnAcOn();
        }
    }

    public static Location getLastKnownLocation(Context ctx) {
        try {
            LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    Location loc = lm.getLastKnownLocation(provider);
                    if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                        best = loc;
                    }
                } catch (SecurityException ignored) {
                }
            }
            return best;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static void saveCurrentHomeLocation(Context ctx) {
        Location loc = getLastKnownLocation(ctx);
        if (loc != null) {
            saveHomeLocation(ctx, loc.getLatitude(), loc.getLongitude());
            BlackBox.note("CabinOverheatGuard: saved Home at " + loc.getLatitude() + "," + loc.getLongitude());
        } else {
            BlackBox.note("CabinOverheatGuard: no GPS location available to save Home");
        }
    }

    public static void tickFromTelemetry(Context ctx) {
        if (ctx == null || !isEnabled(ctx)) return;
        Context app = ctx.getApplicationContext();
        var readings = Telemetry.get().readings();
        Integer temp = readings.code(Signal.TEMP_INSIDE);
        if (temp == null) return;
        Integer gear = readings.code(Signal.GEAR);
        // Park is commonly 1 (or 0 when unmapped in some builds); verify against Telemetry.java output
        boolean parked = gear != null && (gear == 1 || gear == 0);
        boolean acOn = false; // Conservative default when HVAC power state is not exposed
        Location loc = getLastKnownLocation(app);
        long now = SystemClock.elapsedRealtime();
        maybeTriggerRapidCool(app, parked, temp.floatValue(), loc, now);
        evaluate(app, parked, acOn, temp.floatValue(), loc, now, new AcController() {
            @Override
            public void turnAcOn() {
                maybeCloseSunshade(app, "overheat");
                BlackBox.note("CabinOverheatGuard: turning AC ON (cabin=" + temp + "C)");
                ButtonActions.perform(app, ButtonAction.fromKey("climate_power"), CameraKeeper.Why.BUTTON);
            }

            @Override
            public void turnAcOff() {
                BlackBox.note("CabinOverheatGuard: 15m overheat window ended, turning AC OFF");
                ButtonActions.perform(app, ButtonAction.fromKey("climate_power"), CameraKeeper.Why.BUTTON);
            }
        });
    }

    public static boolean isRapidCoolEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_RAPID_ENABLED, false);
    }

    public static void setRapidCoolEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_RAPID_ENABLED, enabled).apply();
    }

    public static void maybeTriggerRapidCool(Context ctx, boolean parked, float cabinTempC, Location loc, long nowMs) {
        if (!isRapidCoolEnabled(ctx) || !parked) return;
        if (isAtHome(ctx, loc)) return;
        if (cabinTempC < RAPID_COOL_TEMP_C) return;
        SharedPreferences p = prefs(ctx);
        long last = p.getLong(KEY_LAST_RAPID_MS, 0L);
        if (last > 0L && (nowMs - last) < RAPID_COOL_COOLDOWN_MS) return;
        p.edit().putLong(KEY_LAST_RAPID_MS, nowMs).apply();
        maybeCloseSunshade(ctx.getApplicationContext(), "rapid_cool_28c");
        BlackBox.note("CabinOverheatGuard: rapid cool at >=28C (cabin=" + cabinTempC + "C, window vent unavailable in CarMoves)");
        SentryAlerts.sendEvent(ctx.getApplicationContext(), "Zeekr 7X Cabin Guard", "Rapid cooling triggered at " + cabinTempC + " C (outside 300 m Home).", "overheat_rapid_cool", RAPID_COOL_COOLDOWN_MS);
        ButtonActions.perform(ctx.getApplicationContext(), ButtonAction.fromKey("climate_power"), CameraKeeper.Why.BUTTON);
    }

    public static boolean isCloseSunshadeOnHeatEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_CLOSE_SUNSHADE, true);
    }

    public static void setCloseSunshadeOnHeatEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_CLOSE_SUNSHADE, enabled).apply();
    }

    private static void maybeCloseSunshade(Context ctx, String reason) {
        if (!isCloseSunshadeOnHeatEnabled(ctx)) return;
        ButtonAction action = ButtonAction.fromKey("close_sunshade");
        if (action != null && action != ButtonAction.NONE) {
            BlackBox.note("CabinOverheatGuard: closing sunshade (" + reason + ")");
            SentryAlerts.sendEvent(ctx.getApplicationContext(), "Zeekr 7X Sunshade", "Closing sunshade (" + reason + ").", "overheat_sunshade_" + reason, RAPID_COOL_COOLDOWN_MS);
            ButtonActions.perform(ctx.getApplicationContext(), action, CameraKeeper.Why.BUTTON);
        } else {
            BlackBox.note("CabinOverheatGuard: close_sunshade action not mapped in CarMoves (" + reason + ")");
        }
    }
}
