package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.R
import org.caojun.yitang.domain.City

/** 当前城市的本地持久化；默认上海市（021），定位或手动修改后覆盖。 */
class CityStore(private val context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("city", Context.MODE_PRIVATE)

    fun load(): City {
        val name = prefs.getString(KEY_NAME, null)?.trim().orEmpty()
        val code = prefs.getString(KEY_CODE, null)?.trim().orEmpty()
        if (name.isNotEmpty() && code.isNotEmpty()) return City(name, code)
        return City(context.getString(R.string.city_name), DEFAULT_CITY_CODE)
    }

    fun save(city: City) {
        prefs.edit()
            .putString(KEY_NAME, city.name)
            .putString(KEY_CODE, city.code)
            .apply()
    }

    companion object {
        /** 没保存过城市时的默认值：上海 */
        const val DEFAULT_CITY_CODE = "021"

        private const val KEY_NAME = "city_name"
        private const val KEY_CODE = "city_code"
    }
}
