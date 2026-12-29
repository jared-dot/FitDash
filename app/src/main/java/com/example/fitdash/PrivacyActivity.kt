package com.example.fitdash

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Privacy: FitDash reads your steps, sleep, nutrition, weight and body fat, your activities if you turn on cardio tracking, and, if you allow them, resting heart rate, heart rate variability, blood oxygen and breathing rate, from Health Connect to show " +
                "your dashboard. Weight and body fat readings are saved on this phone so your history can go back further.\n\n" +
                "If Sync to Health Connect is on, the meals and workouts you log are written there, where apps you allow can read them. Import Data reads the meals and workouts other apps shared for the dates you choose, and any files you open stay on this phone.\n\n" +
                "If you connect Google Health under Apps & Devices, FitDash reads your steps, sleep, heart rate, weight and body fat straight from Google's servers, with a sign-in you give in your browser. It only reads. The sign-in is encrypted on this phone, and Disconnect ends it and deletes what was read, apart from weigh-ins in your history. Renpho Health is read through Health Connect.\n\n" +
                "The AI is optional. It's the provider you choose in Settings under AI Provider, which has its own privacy policy. With Auto-Fallback on, it can also be another one you set up. If you tap Analyze, FitDash sends it a summary of your " +
                "workouts with their effort and notes, steps, sleep and its stages, any recovery readings, mood, check-ins, water and caffeine if you track them, the foods logged today and in the week before, here or in apps that share them, nutrition, weight, body fat, DEXA results, height, sex, lifting experience, phase, goals and any activities shown in the Steps card. To sort new exercises, only their names are sent. The photos of a meal, one or up to three angles and one of what was left, with its weights, portion references and note, or the name of a dish, go to the AI you chose under AI Provider, and only when you tap Estimate. With Auto-Fallback on, that can be another one you set up. The location in them is removed first. With Keep Meal Photos on, a small copy of each stays on this phone for 7 days, and is left out of backups. Your name and profile photo are not sent. " +
                "On Google's free tier, that content may be used to improve Google's products.\n\n" +
                "Barcodes and Nutrition Facts labels are read on this phone by Google's ML Kit. The camera picture is never saved or sent, though ML Kit may tell Google how well it runs.\n\n" +
                "Searching for a food sends what you type, or a barcode, to the food databases that are on in Settings: Open Food Facts, USDA, and FatSecret if you added a key. A barcode none of them has nutrition for is looked up by name at UPCitemdb, unless you turn that off there. Your food diary itself isn't sent to them.\n\n" +
                "If Check on Startup is on, opening FitDash asks GitHub for the newest version, at most once an hour. Nothing about you is sent with it. What you enter in the setup guide stays on this phone.\n\n" +
                "Nothing else leaves this phone."
            textSize = 18f
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
        })
    }
}
