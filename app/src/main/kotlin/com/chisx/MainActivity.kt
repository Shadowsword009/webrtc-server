package com.example.chisx

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var tvMyId: TextView
    private lateinit var tvCopyHint: TextView
    private lateinit var etCallId: EditText
    private lateinit var btnCall: Button
    private lateinit var tvStatus: TextView

    private lateinit var myChisXId: String

    companion object {
        const val EXTRA_MY_ID = "my_id"
        const val EXTRA_REMOTE_ID = "remote_id"
        const val EXTRA_IS_CALLER = "is_caller"
        const val PREFS_NAME = "chisx_prefs"
        const val KEY_USER_ID = "user_id"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvMyId = findViewById(R.id.tvMyId)
        tvCopyHint = findViewById(R.id.tvCopyHint)
        etCallId = findViewById(R.id.etCallId)
        btnCall = findViewById(R.id.btnCall)
        tvStatus = findViewById(R.id.tvStatus)

        myChisXId = getOrCreateUserId()
        tvMyId.text = myChisXId

        // Tap ID to copy
        tvMyId.setOnClickListener { copyToClipboard(myChisXId) }
        tvCopyHint.setOnClickListener { copyToClipboard(myChisXId) }

        btnCall.setOnClickListener {
            val remoteId = etCallId.text.toString().trim()
            when {
                remoteId.isEmpty() -> toast("Enter a ChisX ID")
                remoteId == myChisXId -> toast("That's your own ID")
                else -> startCall(remoteId)
            }
        }
    }

    private fun startCall(remoteId: String) {
        val intent = Intent(this, CallActivity::class.java).apply {
            putExtra(EXTRA_MY_ID, myChisXId)
            putExtra(EXTRA_REMOTE_ID, remoteId)
            putExtra(EXTRA_IS_CALLER, true)
        }
        startActivity(intent)
    }

    private fun getOrCreateUserId(): String {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_USER_ID, null) ?: run {
            val newId = "cx_" + UUID.randomUUID().toString().replace("-", "").take(8)
            prefs.edit().putString(KEY_USER_ID, newId).apply()
            newId
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ChisX ID", text))
        toast("ID copied")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
