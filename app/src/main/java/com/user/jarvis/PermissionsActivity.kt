package com.user.jarvis

import android.app.Activity
import android.os.Bundle
import androidx.core.app.ActivityCompat

/**
 * Прозрачное окно, которое показывает системный запрос разрешений
 * (контакты, звонки) и сразу закрывается.
 */
class PermissionsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = intent.getStringArrayExtra("perms")
        if (perms == null || perms.isEmpty()) {
            finish()
            return
        }
        ActivityCompat.requestPermissions(this, perms, 77)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}
