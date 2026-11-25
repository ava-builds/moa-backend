package com.moa.firebase

import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.moa.Env
import java.io.File

/**
 * Connects to the team's Firebase project.
 *
 * Where the key comes from (first one found wins):
 *  1. FIREBASE_SERVICE_ACCOUNT  -> the whole service-account JSON pasted as one env variable or .env line (good for Render)
 *  2. GOOGLE_APPLICATION_CREDENTIALS -> a path to the JSON file (good for your Mac)
 *  3. ./serviceAccountKey.json in the project folder
 *
 * NEVER commit the key file to GitHub (.gitignore already blocks it).
 */
object FirebaseSetup {
    fun init() {
        if (FirebaseApp.getApps().isNotEmpty()) return

        val json = Env["FIREBASE_SERVICE_ACCOUNT"]
        val localFile = File("serviceAccountKey.json")
        val credentials = when {
            !json.isNullOrBlank() -> GoogleCredentials.fromStream(json.byteInputStream())
            localFile.exists() -> GoogleCredentials.fromStream(localFile.inputStream())
            else -> GoogleCredentials.getApplicationDefault()
        }

        FirebaseApp.initializeApp(
            FirebaseOptions.builder().setCredentials(credentials).build()
        )
    }
}
