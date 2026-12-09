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
        private const val EXTRA_RECOMMENDED_PREFIXES =
            "org.caojun.apppicker.extra.RECOMMENDED_PREFIXES"
        private const val EXTRA_RECOMMENDED_TITLE =
            "org.caojun.apppicker.extra.RECOMMENDED_TITLE"
        private const val EXTRA_OTHERS_TITLE =
            "org.caojun.apppicker.extra.OTHERS_TITLE"

        fun newIntent(
            context: Context,
            selected: Set<String>,
            recommendedPrefixes: Set<String> = emptySet(),
            recommendedTitle: String = "",
            othersTitle: String = ""
        ): Intent =
            Intent(context, AppPickerActivity::class.java)
                .putExtra(EXTRA_INITIAL, selected.toTypedArray())
                .putExtra(EXTRA_RECOMMENDED_PREFIXES, recommendedPrefixes.toTypedArray())
                .putExtra(EXTRA_RECOMMENDED_TITLE, recommendedTitle)
                .putExtra(EXTRA_OTHERS_TITLE, othersTitle)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initial = intent.getStringArrayExtra(EXTRA_INITIAL)?.toSet().orEmpty()
        val recommendedPrefixes = intent
            .getStringArrayExtra(EXTRA_RECOMMENDED_PREFIXES)
            ?.toSet()
            .orEmpty()
        val recommendedTitle = intent.getStringExtra(EXTRA_RECOMMENDED_TITLE).orEmpty()
        val othersTitle = intent.getStringExtra(EXTRA_OTHERS_TITLE).orEmpty()

        setContent {
            MaterialTheme {
                AppPickerScreen(
                    initialSelected = initial,
                    recommendedPrefixes = recommendedPrefixes,
                    recommendedTitle = recommendedTitle,
                    othersTitle = othersTitle,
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
