/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.sound;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

import com.kooo.evcam.R;

public final class OutsideVoicePickerActivity extends Activity {

    private static final String[] LABELS = {
            "Go First",
            "Thank You",
            "Thank You (Male)",
            "Hello",
            "Horse",
            "Sweet Kitty Meow",
            "Cartoon Thank You",
            "Horse Fast Gallop"
    };

    private static final int[] RES_IDS = {
            R.raw.outside_voice_go_first,
            R.raw.outside_voice_thank_you,
            R.raw.outside_voice_thank_you,
            R.raw.outside_voice_hello,
            R.raw.outside_voice_horse,
            R.raw.sweet_kitty_meow_93,
            R.raw.cartoon_says_thank_you_383,
            R.raw.horse_fast_gallop_in_the_dirt_77
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new AlertDialog.Builder(this)
                .setTitle(R.string.smart_button_action_outside_picker)
                .setItems(LABELS, (dialog, which) -> {
                    if (which >= 0 && which < RES_IDS.length) {
                        OutsideVoice.play(getApplicationContext(), RES_IDS[which], LABELS[which]);
                    }
                    finish();
                })
                .setOnCancelListener(dialog -> finish())
                .show();
    }
}
