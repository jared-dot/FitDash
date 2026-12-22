package com.example.fitdash

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Privacy: FitDash reads your steps, sleep and nutrition from Health Connect to show your " +
                "dashboard.\n\nThe AI Coach is optional. If you add a Gemini API key and tap Analyze My Week, " +
                "FitDash sends a 7-day summary of your workouts, steps, sleep and nutrition to Google's Gemini API. " +
                "On Google's free tier, that content may be used to improve Google's products.\n\n" +
                "Nothing is sent unless you tap that button."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
