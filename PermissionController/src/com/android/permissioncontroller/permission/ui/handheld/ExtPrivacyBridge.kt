/*
 * Copyright (C) 2026 f19t
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.permissioncontroller.permission.ui.handheld

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Settings

/**
 * 通过反射安全访问框架侧的虚拟定位与空白通行证管理器，
 * 避免 PermissionController（system_current APEX）直接依赖 @hide 符号。
 */
@Suppress("UNCHECKED_CAST", "PrivateApi")
object ExtPrivacyBridge {
    private const val KEY_MASTER = "ext_features_enabled"
    private const val KEY_VIRTUAL_LOCATION = "ext_virtual_location"
    private const val KEY_BLANK_PASS = "ext_blank_pass"

    const val DURATION_ALWAYS = 0
    const val DURATION_ONCE = 2

    // Intent.EXTRA_USER_ID is hidden from system_current. Keep the key in sync with ExtSettings.
    private const val EXTRA_USER_ID = "android.intent.extra.USER_ID"
    private const val EXT_SETTINGS_PKG = "org.f19t.settings"
    private const val ACTION_VIRTUAL_LOCATION = "org.f19t.settings.action.VIRTUAL_LOCATION"
    private const val ACTION_BLANK_PASS_APP = "org.f19t.settings.action.BLANK_PASS_APP"

    data class PlaceItem(val id: Long, val name: String, val info: String)

    data class BlankStatus(val eligible: Boolean, val blank: Boolean, val readCount: Int)

    fun isVirtualLocationOn(context: Context): Boolean {
        val resolver = context.contentResolver
        return Settings.Secure.getInt(resolver, KEY_MASTER, 1) != 0 &&
            Settings.Secure.getInt(resolver, KEY_VIRTUAL_LOCATION, 0) == 1
    }

    fun isBlankPassOn(context: Context): Boolean {
        val resolver = context.contentResolver
        return Settings.Secure.getInt(resolver, KEY_MASTER, 1) != 0 &&
            Settings.Secure.getInt(resolver, KEY_BLANK_PASS, 0) == 1
    }

    /** 将权限组映射到 BlankPassApp.ITEM_*（相册保留原生「选定照片」选择器，不重复加按钮）。 */
    fun blankItemForGroup(groupName: String?): Int = when (groupName) {
        Manifest.permission_group.CONTACTS -> 1
        Manifest.permission_group.CALL_LOG -> 2
        Manifest.permission_group.SMS -> 4
        Manifest.permission_group.CALENDAR -> 8
        Manifest.permission_group.PHONE -> 16
        Manifest.permission_group.MICROPHONE -> 512
        Manifest.permission_group.ACTIVITY_RECOGNITION,
        Manifest.permission_group.SENSORS -> 1024
        Manifest.permission_group.CAMERA -> 2048
        else -> 0
    }

    private fun getSystemServiceBinder(name: String): IBinder? = runCatching {
        val sm = Class.forName("android.os.ServiceManager")
        val getService = sm.getMethod("getService", String::class.java)
        getService.invoke(null, name) as? IBinder
    }.getOrNull()

    // AIDL 生成的 Proxy 可能是私有类，反射调用使用公开接口上的方法。
    private val virtualManagerClass get() = Class.forName("android.location.IVirtualLocationManager")
    private val blankManagerClass get() = Class.forName("android.app.IBlankPassManager")

    private fun virtualLocationManager(): Any? = runCatching {
        val binder = getSystemServiceBinder(Context.LOCATION_SERVICE) ?: return null
        val stub = Class.forName("android.location.ILocationManager\$Stub")
        val lm = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: return null
        Class.forName("android.location.ILocationManager")
            .getMethod("getVirtualLocationManager").invoke(lm)
    }.getOrNull()

    private fun blankPassManager(): Any? = runCatching {
        val binder = getSystemServiceBinder(Context.APP_OPS_SERVICE) ?: return null
        val stub = Class.forName("com.android.internal.app.IAppOpsService\$Stub")
        val aos = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: return null
        Class.forName("com.android.internal.app.IAppOpsService")
            .getMethod("getBlankPassManager").invoke(aos)
    }.getOrNull()

    fun getPlaces(): List<PlaceItem> = runCatching {
        val mgr = virtualLocationManager() ?: return emptyList()
        val list = virtualManagerClass.getMethod("getPlaces").invoke(mgr) as? List<*> ?: return emptyList()
        list.mapNotNull { obj ->
            if (obj == null) return@mapNotNull null
            val cls = obj.javaClass
            val id = cls.getField("id").getLong(obj)
            val name = (cls.getField("name").get(obj) as? String).orEmpty()
            val info = (cls.getField("description").get(obj) as? String).orEmpty()
            if (id <= 0L || name.isEmpty()) null else PlaceItem(id, name, info)
        }
    }.getOrDefault(emptyList())

    fun getRulePlaceId(pkg: String, userId: Int): Long = runCatching {
        val mgr = virtualLocationManager() ?: return 0L
        val rules = virtualManagerClass.getMethod("getRules").invoke(mgr) as? List<*> ?: return 0L
        for (obj in rules) {
            if (obj == null) continue
            val cls = obj.javaClass
            val rPkg = cls.getField("packageName").get(obj) as? String
            val rUser = cls.getField("userId").getInt(obj)
            if (rPkg == pkg && rUser == userId) {
                return cls.getField("placeId").getLong(obj)
            }
        }
        0L
    }.getOrDefault(0L)

    fun setRule(pkg: String, userId: Int, placeId: Long, duration: Int): Boolean = runCatching {
        val mgr = virtualLocationManager() ?: return false
        virtualManagerClass.getMethod(
            "setRule",
            String::class.java,
            Int::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        ).invoke(mgr, pkg, userId, placeId, duration)
        true
    }.getOrDefault(false)

    fun removeRule(pkg: String, userId: Int): Boolean = runCatching {
        val mgr = virtualLocationManager() ?: return false
        virtualManagerClass.getMethod(
            "removeRule",
            String::class.java,
            Int::class.javaPrimitiveType,
        ).invoke(mgr, pkg, userId)
        true
    }.getOrDefault(false)

    fun getBlankStatus(pkg: String, userId: Int, itemFlag: Int): BlankStatus = runCatching {
        if (itemFlag == 0) return BlankStatus(false, false, 0)
        val mgr = blankPassManager() ?: return BlankStatus(false, false, 0)
        val app = blankManagerClass.getMethod(
            "getApp",
            String::class.java,
            Int::class.javaPrimitiveType,
        ).invoke(mgr, pkg, userId) ?: return BlankStatus(false, false, 0)
        val cls = app.javaClass
        val available = cls.getField("available").getInt(app)
        val blank = cls.getField("blank").getInt(app)
        val counts = cls.getField("readCounts").get(app) as? IntArray
        val idx = Integer.numberOfTrailingZeros(itemFlag)
        val count = if (counts != null && idx in counts.indices) counts[idx] else 0
        BlankStatus(
            eligible = (available and itemFlag) != 0,
            blank = (blank and itemFlag) != 0,
            readCount = count,
        )
    }.getOrDefault(BlankStatus(false, false, 0))

    fun setBlank(pkg: String, userId: Int, itemFlag: Int, enabled: Boolean): Boolean = runCatching {
        if (itemFlag == 0) return false
        val mgr = blankPassManager() ?: return false
        blankManagerClass.getMethod(
            "setBlank",
            String::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).invoke(mgr, pkg, userId, itemFlag, enabled)
        true
    }.getOrDefault(false)

    fun openVirtualSettings(context: Context) {
        val intent = Intent(ACTION_VIRTUAL_LOCATION)
            .setPackage(EXT_SETTINGS_PKG)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openBlankAppSettings(context: Context, pkg: String, userId: Int) {
        val intent = Intent(ACTION_BLANK_PASS_APP)
            .setPackage(EXT_SETTINGS_PKG)
            .putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
            .putExtra(EXTRA_USER_ID, userId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
