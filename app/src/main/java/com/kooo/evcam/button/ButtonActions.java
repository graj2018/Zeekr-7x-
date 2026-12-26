/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.button;

import android.content.Context;
import android.os.SystemClock;
import android.widget.Toast;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.R;
import com.kooo.evcam.camera.CameraKeeper;
import com.kooo.evcam.overlay.QuickActions;
import com.kooo.evcam.sound.DriveSound;

import com.kooo.evcam.sound.OutsideVoice;
import android.content.Intent;
import com.kooo.evcam.sound.OutsideVoicePickerActivity;

import com.kooo.evcam.telemetry.Signal;
import com.kooo.evcam.telemetry.Telemetry;

/**
 * 按下去做选的那一件事（{@link ButtonAction}）：悬浮按钮的点击 / 长按、灵动贴的单击 / 双击都走这一份
 * （项目所有者 2026-11-15：两边的动作合成一份列表，原有的全部保留）。都在主线程上叫。
 */
public final class ButtonActions {

    private static final String TAG = "ButtonActions";
    public static final String ACTION_OUTSIDE_THANK_YOU = "outside_voice_thank_you";
    
public static final String ACTION_OUTSIDE_HELLO = "outside_voice_hello";
    public static final String ACTION_OUTSIDE_HORSE = "outside_voice_horse";
    
public static final String ACTION_OUTSIDE_CYCLE = "outside_voice_cycle";
    public static final String ACTION_OUTSIDE_PICKER = "outside_voice_picker";
    public static final String ACTION_CABIN_OVERHEAT_TOGGLE = "cabin_overheat_toggle";



    /** 连按驾驶模式向上、向下时，这么久（毫秒）之内接着上一次的目标算。 */
    static final long DRIVE_TARGET_MS = 2000L;
    static final int MAX_STEPS = 10;

    /** 刚要切到的驾驶模式、什么时候要的（{@link #stepDriveMode}）；0 = 没有。只在主线程上碰。 */
    private static int driveTarget;
    private static long driveTargetAt;

    private ButtonActions() {
    }

    /** 做一件。{@code why} 说是谁按的（{@link CameraKeeper.Why#FLOATING} 悬浮按钮、{@link CameraKeeper.Why#BUTTON} 灵动贴）。 */
    public static void perform(Context app, ButtonAction action, CameraKeeper.Why why) {
        perform(app, action, why, 1);
    }

    public static void perform(Context app, ButtonAction action, CameraKeeper.Why why, int steps) {
        if (action == null) {
            return;
        }
        com.kooo.evcam.screen.ScreenState.userActed(why == CameraKeeper.Why.FLOATING ? "floating" : "button");
        int n = action.stepwise() ? Math.max(1, Math.min(MAX_STEPS, steps)) : 1;
        if (ACTION_OUTSIDE_THANK_YOU.equals(action.key)) {
            OutsideVoice.play(app, R.raw.outside_voice_thank_you, "Thank you");
            return;
        }
        
if (ACTION_OUTSIDE_HELLO.equals(action.key)) {
            OutsideVoice.play(app, R.raw.outside_voice_hello, "Hello");
            return;
        }
        if (ACTION_OUTSIDE_HORSE.equals(action.key)) {
            OutsideVoice.play(app, R.raw.outside_voice_horse, "Horse");
            return;
        }
        
if (ACTION_OUTSIDE_CYCLE.equals(action.key)) {
            OutsideVoice.playNext(app);
            return;
        }
        if (ACTION_CABIN_OVERHEAT_TOGGLE.equals(action.key)) {
            boolean next = !com.kooo.evcam.zeekr.CabinOverheatGuard.isEnabled(app);
            com.kooo.evcam.zeekr.CabinOverheatGuard.setEnabled(app, next);
            Toast.makeText(app, next ? "Cabin Overheat Protection: ON" : "Cabin Overheat Protection: OFF", Toast.LENGTH_SHORT).show();
            return;
        }
        if (ACTION_OUTSIDE_PICKER.equals(action.key)) {
            Intent intent = new Intent(app, OutsideVoicePickerActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(intent);
            return;
        }


        if (action.floating != null) {
            try {
                QuickActions.perform(app, action.floating, why);
            } catch (RuntimeException e) {
                AppLog.w(TAG, "action " + action.key + " failed: " + e);
            }
        } else if (action.driveMode != 0) {
            writeDriveMode(app, action.driveMode, why);
        } else if (action.driveModeStep != 0) {
            stepDriveMode(app, action.driveModeStep * n, why);
        } else if (action.gearStep != 0) {
            for (int i = 0; i < n; i++) {
                DriveSound.shift(action.gearStep);
            }
        } else if (action.stepCar != null) {
            String label = action.label(app);
            CarMoves.run(app, why, action.key, action.stepCar.apply(n), result -> carResult(app, label, result));
        } else if (action.car != null) {
            String label = action.label(app);
            CarMoves.run(app, why, action.key, action.car, result -> carResult(app, label, result));
        } else if (action.media != null) {
            for (int i = 0; i < n; i++) {
                if (!action.media.perform(app)) {
                    Toast.makeText(app, app.getString(R.string.msg_car_action_unavailable, action.label(app)),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
            }
        }
    }

    /** 写车的没做成（主线程）：提示一句为什么。做成了不提示：车上看得到。 */
    private static void carResult(Context app, String label, CarMoves.Result result) {
        String text = CarMoves.failureText(app, label, result);
        if (text != null) {
            Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
        }
    }

    private static void stepDriveMode(Context app, int step, CameraKeeper.Why why) {
        boolean recent = driveTarget != 0 && SystemClock.elapsedRealtime() - driveTargetAt < DRIVE_TARGET_MS;
        Integer from = recent ? Integer.valueOf(driveTarget) : Telemetry.get().readings().code(Signal.DRIVE_MODE);
        int to = ButtonAction.nextDriveMode(from, step);
        if (to == 0) {
            Toast.makeText(app, R.string.msg_drive_mode_failed, Toast.LENGTH_SHORT).show();
        } else if (to != from) {
            writeDriveMode(app, to, why);
        }
    }

    private static void writeDriveMode(Context app, int mode, CameraKeeper.Why why) {
        driveTarget = mode;
        driveTargetAt = SystemClock.elapsedRealtime();
        CarMoves.run(app, why, "drive_mode", CarMoves.driveMode(mode), result -> {
            if (result != CarMoves.Result.DONE) {
                driveTarget = 0;
                Toast.makeText(app, R.string.msg_drive_mode_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }
}