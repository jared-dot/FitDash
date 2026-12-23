package com.example.fitdash

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Privacy: FitDash reads your steps, sleep, nutrition, weight and body fat, and your activities if you turn on cardio tracking, from Health Connect to show " +
                "your dashboard. Weight and body fat readings are saved on this phone so your history can go back further.\n\n" +
                "The AI Coach is optional. If you add a Gemini API key and tap Analyze, FitDash sends a summary of your " +
                "workouts, steps, sleep, nutrition, weight, body fat, DEXA results, height, sex, lifting experience, phase, goals and any activities shown in the Steps card to Google's Gemini API. If you ask Gemini to sort exercises, only their names are sent. Your name and photo are not sent. " +
                "On Google's free tier, that content may be used to improve Google's products.\n\n" +
                "Nothing is sent unless you tap one of those buttons."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
