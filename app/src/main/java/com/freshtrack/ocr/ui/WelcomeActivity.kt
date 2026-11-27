package com.freshtrack.ocr.ui

import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.GuestSession
import com.freshtrack.ocr.auth.SupabaseClientProvider
import com.google.android.material.button.MaterialButton
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WelcomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Guest mode is read from storage (instant), so check it before drawing anything.
        GuestSession.restore(this)
        if (GuestSession.isGuestActive) {
            openHome()
            return
        }

        setContentView(R.layout.activity_welcome)

        // Hide the screen until we know whether the user is logged in.
        // This stops the welcome screen from flashing for logged-in users.
        findViewById<View>(android.R.id.content).visibility = View.INVISIBLE

        val btnLogin = findViewById<MaterialButton>(R.id.btnWelcomeLogin)
        val btnSignup = findViewById<MaterialButton>(R.id.btnWelcomeSignup)
        val tvGuest = findViewById<TextView>(R.id.tvContinueGuest)

        // Underline the guest option, like a link.
        tvGuest.paintFlags = tvGuest.paintFlags or Paint.UNDERLINE_TEXT_FLAG

        btnLogin.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        btnSignup.setOnClickListener {
            startActivity(Intent(this, SignupActivity::class.java))
        }

        tvGuest.setOnClickListener {
            GuestSession.start(this)
            openHome()
        }

        checkExistingSession()
    }

    private fun checkExistingSession() {
        lifecycleScope.launch {
            try {
                val loggedIn = withContext(Dispatchers.IO) {
                    SupabaseClientProvider.client.auth.awaitInitialization()
                    SupabaseClientProvider.client.auth.currentSessionOrNull() != null
                }

                if (loggedIn) {
                    GuestSession.clear(this@WelcomeActivity)
                    openHome()
                } else {
                    // Not logged in: now it's safe to show the welcome screen.
                    showWelcome()
                }
            } catch (e: Exception) {
                // If the check fails, show the welcome screen so the user can log in.
                Log.e(TAG, "Session check failed", e)
                showWelcome()
            }
        }
    }

    private fun showWelcome() {
        findViewById<View>(android.R.id.content).visibility = View.VISIBLE
    }

    private fun openHome() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    companion object {
        private const val TAG = "WelcomeActivity"
    }
}