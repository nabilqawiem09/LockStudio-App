package com.lockstudio.depth

import android.app.Activity
import android.content.Intent
import android.os.Bundle

// Lets scripts/device_test.py choose a picture the way the settings screens do.
class PickProbe : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null) PhotoPicker.open(this, intent.getStringExtra("type") ?: PhotoPicker.IMAGE, 1)
    }

    @Deprecated("Same callback as the settings screens")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result == RESULT_OK) SmartWidgets.importPhoto(this, data) { finish() } else finish()
    }
}
