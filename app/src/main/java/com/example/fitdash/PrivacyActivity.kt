package com.example.fitdash

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Privacy: FitDash reads your steps, sleep, nutrition, weight and body fat from Health Connect to show " +
                "your dashboard. Weight and body fat readings are saved on this phone so your history can go back further.\n\n" +
                "The AI Coach is optional. If you add a Gemini API key and tap Analyze My Week, FitDash sends a summary of your " +
                "workouts, steps, sleep and nutrition to Google's Gemini API. Your weight, body fat, name and photo are not sent. " +
                "On Google's free tier, that content may be used to improve Google's products.\n\n" +
                "Nothing is sent unless you tap that button."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
