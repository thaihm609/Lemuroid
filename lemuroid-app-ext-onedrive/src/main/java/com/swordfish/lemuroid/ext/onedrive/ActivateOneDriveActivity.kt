package com.swordfish.lemuroid.ext.onedrive

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.swordfish.lemuroid.ext.onedrive.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Links / unlinks OneDrive.
 *
 * Sign-in uses the device code flow: a short code is displayed and the user confirms it
 * on https://microsoft.com/devicelogin from any other device. Works with a TV remote.
 */
class ActivateOneDriveActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private var dialog: AlertDialog? = null
    private lateinit var auth: OneDriveAuth

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth = OneDriveAuth(applicationContext)

        when {
            !auth.isClientConfigured() -> {
                toast(getString(R.string.onedrive_missing_client_id))
                finish()
            }
            auth.isSignedIn() -> showSignOutDialog()
            else -> startDeviceCodeFlow()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }

    private fun showSignOutDialog() {
        val account = auth.getAccountName() ?: "OneDrive"
        dialog =
            AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle(R.string.onedrive_sign_out_title)
                .setMessage(getString(R.string.onedrive_sign_out_message, account))
                .setPositiveButton(R.string.onedrive_sign_out_confirm) { _, _ ->
                    auth.signOut()
                    toast(getString(R.string.onedrive_sign_out_success))
                    finish()
                }
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
    }

    private fun startDeviceCodeFlow() {
        dialog = showLoadingDialog()

        scope.launch {
            val deviceCode =
                try {
                    withContext(Dispatchers.IO) { auth.requestDeviceCode() }
                } catch (e: Throwable) {
                    toast(getString(R.string.onedrive_sign_in_failed, e.message ?: e.javaClass.simpleName))
                    finish()
                    return@launch
                }

            dialog?.dismiss()
            dialog = showCodeDialog(deviceCode)
            pollForToken(deviceCode)
        }
    }

    private suspend fun pollForToken(deviceCode: OneDriveAuth.DeviceCode) {
        var interval = deviceCode.intervalSeconds.coerceAtLeast(1)
        val expiresAt = System.currentTimeMillis() + deviceCode.expiresInSeconds * 1000

        while (scope.isActive && System.currentTimeMillis() < expiresAt) {
            delay(interval * 1000)

            when (val result = withContext(Dispatchers.IO) { auth.pollToken(deviceCode.deviceCode) }) {
                OneDriveAuth.PollResult.Pending -> Unit
                OneDriveAuth.PollResult.SlowDown -> interval += 5
                OneDriveAuth.PollResult.Success -> {
                    val account = auth.getAccountName() ?: "OneDrive"
                    toast(getString(R.string.onedrive_sign_in_success, account))
                    finish()
                    return
                }
                OneDriveAuth.PollResult.Expired -> break
                is OneDriveAuth.PollResult.Failure -> {
                    toast(getString(R.string.onedrive_sign_in_failed, result.error))
                    finish()
                    return
                }
            }
        }

        toast(getString(R.string.onedrive_sign_in_expired))
        finish()
    }

    private fun showLoadingDialog(): AlertDialog {
        val padding = dp(24)
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padding, padding, padding, padding)
                addView(ProgressBar(context))
                addView(
                    TextView(context).apply {
                        text = getString(R.string.onedrive_connecting)
                        setPadding(padding, 0, 0, 0)
                    },
                )
            }

        return AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle(R.string.onedrive_sign_in_title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun showCodeDialog(deviceCode: OneDriveAuth.DeviceCode): AlertDialog {
        val padding = dp(24)
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padding, dp(8), padding, 0)

                addView(
                    TextView(context).apply {
                        text = getString(R.string.onedrive_sign_in_step_open, deviceCode.verificationUri)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    },
                )
                addView(
                    TextView(context).apply {
                        text = getString(R.string.onedrive_sign_in_step_code)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        setPadding(0, dp(16), 0, 0)
                    },
                )
                addView(
                    TextView(context).apply {
                        text = deviceCode.userCode
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                        letterSpacing = 0.15f
                        gravity = Gravity.CENTER
                        setTextIsSelectable(true)
                        setPadding(0, dp(12), 0, dp(12))
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ProgressBar(context, null, android.R.attr.progressBarStyleSmall),
                        )
                        addView(
                            TextView(context).apply {
                                text = getString(R.string.onedrive_waiting)
                                setPadding(dp(12), 0, 0, 0)
                            },
                        )
                    },
                )
            }

        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deviceCode.verificationUri))
        val hasBrowser = browserIntent.resolveActivity(packageManager) != null

        val builder =
            AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle(R.string.onedrive_sign_in_title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }

        if (hasBrowser) {
            // Listener is replaced after show() so that the dialog stays open.
            builder.setNeutralButton(R.string.onedrive_open_browser, null)
        }

        val codeDialog = builder.show()
        codeDialog.setCanceledOnTouchOutside(false)

        if (hasBrowser) {
            codeDialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                try {
                    startActivity(browserIntent)
                } catch (e: ActivityNotFoundException) {
                    toast(deviceCode.verificationUri)
                }
            }
        }

        return codeDialog
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

    private fun toast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private val DIALOG_THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert
    }
}
