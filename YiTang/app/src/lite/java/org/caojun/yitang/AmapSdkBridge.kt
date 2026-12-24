package org.caojun.yitang

import android.content.Context

/** lite 版本：不引入高德 Android SDK，无需做 SDK 隐私合规。 */
internal fun applyAmapSdkPrivacy(context: Context) = Unit

/** lite 版本：没有 Android 平台 Key。 */
internal fun readAmapAndroidKey(context: Context): String = ""
