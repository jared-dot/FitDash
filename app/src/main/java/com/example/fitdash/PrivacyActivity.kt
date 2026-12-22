package com.example.fitdash

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Privacy: FitDash reads your steps, sleep and nutrition from Health Connect only to " +
                "show your dashboard. It does not store or share that data and has no internet permission."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
