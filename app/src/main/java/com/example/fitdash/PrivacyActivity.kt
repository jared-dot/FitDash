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
                "If Sync to Health Connect is on, the meals and workouts you log are written there, where apps you allow can read them. Import Data reads the meals and workouts other apps shared for the dates you choose, and any files you open stay on this phone.\n\n" +
                "The AI Coach is optional. If you add a Gemini API key and tap Analyze, FitDash sends a summary of your " +
                "workouts, steps, sleep, nutrition, weight, body fat, DEXA results, height, sex, lifting experience, phase, goals and any activities shown in the Steps card to Google's Gemini API. If you ask Gemini to sort exercises, only their names are sent. A meal photo with its weights, portion references and note is sent only when you tap Analyze or Estimate on it, without the photo's location, and a dish's name only when you ask for an estimate. Your name and photo are not sent. " +
                "On Google's free tier, that content may be used to improve Google's products.\n\n" +
                "Barcodes are read on this phone by Google's ML Kit. The camera picture is never saved or sent, though ML Kit may tell Google how well it runs.\n\n" +
                "Searching for a food sends what you type, or a barcode, to the food databases that are on in Settings: Open Food Facts, and USDA and FatSecret if you added a key. Your food diary itself isn't sent to them.\n\n" +
                "Nothing else leaves this phone."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
