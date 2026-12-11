package com.finalexam.to_do_list.controller.home

import android.os.Build
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager

internal fun Window.resizeForKeyboard() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Fit the floating window itself so only its available height changes.
        attributes = attributes.apply {
            fitInsetsTypes = fitInsetsTypes or WindowInsets.Type.ime()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
    } else {
        @Suppress("DEPRECATION")
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}
