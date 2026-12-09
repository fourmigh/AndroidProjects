package org.caojun.apppicker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme

class AppPickerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SELECTED = "org.caojun.apppicker.extra.SELECTED"
        private const val EXTRA_INITIAL = "org.caojun.apppicker.extra.INITIAL"

        fun newIntent(context: Context, selected: Set<String>): Intent =
            Intent(context, AppPickerActivity::class.java)
                .putExtra(EXTRA_INITIAL, selected.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initial = intent.getStringArrayExtra(EXTRA_INITIAL)?.toSet().orEmpty()
        setContent {
            MaterialTheme {
                AppPickerScreen(
                    initialSelected = initial,
                    onSave = { selected ->
                        setResult(
                            RESULT_OK,
                            Intent().putExtra(EXTRA_SELECTED, selected.toTypedArray())
                        )
                        finish()
                    },
                    onCancel = { finish() }
                )
            }
        }
    }
}
