package org.caojun.shizukuledger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import org.caojun.shotocr.classification.repository.CategoryRepository
import org.caojun.shotocr.classification.ui.CategoryManagementScreen

class ClassificationManagementActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CategoryRepository.init(this)
        setContent {
            MaterialTheme {
                CategoryManagementScreen(onBack = { finish() })
            }
        }
    }
}
