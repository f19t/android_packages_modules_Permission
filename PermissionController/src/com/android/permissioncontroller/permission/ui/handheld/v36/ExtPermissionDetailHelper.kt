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

package com.android.permissioncontroller.permission.ui.handheld.v36

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.UserHandle
import androidx.annotation.RequiresApi
import androidx.preference.Preference
import com.android.permissioncontroller.R
import com.android.permissioncontroller.permission.ui.handheld.ExtPrivacyBridge

/**
 * 权限详情页扩展助手（5.5「位置来源」与 5.6「提供空白数据」入口）。
 */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
object ExtPermissionDetailHelper {
    private const val PREF_KEY = "ext_privacy_entry"

    @JvmStatic
    fun update(
        fragment: AppPermissionFragment,
        pkg: String,
        user: UserHandle,
        permGroup: String,
        isGranted: Boolean,
    ) {
        val screen = fragment.preferenceScreen ?: return
        val context = fragment.context ?: return
        val userId = user.identifier

        val pref = screen.findPreference<Preference>(PREF_KEY)
        if (!isGranted) {
            pref?.let { screen.removePreference(it) }
            return
        }

        if (permGroup == Manifest.permission_group.LOCATION &&
            ExtPrivacyBridge.isVirtualLocationOn(context)
        ) {
            val places = ExtPrivacyBridge.getPlaces()
            val currentPlaceId = ExtPrivacyBridge.getRulePlaceId(pkg, userId)
            val match = places.firstOrNull { it.id == currentPlaceId }
            val ensured = pref ?: Preference(context).apply {
                key = PREF_KEY
                order = 50
                screen.addPreference(this)
            }
            ensured.title = context.getString(R.string.ext_location_source)
            ensured.summary = if (match != null) {
                context.getString(R.string.ext_location_virtual_fmt, match.name)
            } else {
                context.getString(R.string.ext_location_real)
            }
            ensured.setOnPreferenceClickListener {
                showLocationDialog(context, fragment, pkg, user, permGroup, places, currentPlaceId)
                true
            }
            return
        }

        val blankFlag = ExtPrivacyBridge.blankItemForGroup(permGroup)
        if (blankFlag != 0 && ExtPrivacyBridge.isBlankPassOn(context)) {
            val status = ExtPrivacyBridge.getBlankStatus(pkg, userId, blankFlag)
            if (!status.eligible) {
                pref?.let { screen.removePreference(it) }
                return
            }
            val ensured = pref ?: Preference(context).apply {
                key = PREF_KEY
                order = 50
                screen.addPreference(this)
            }
            ensured.title = context.getString(R.string.ext_blank_detail_title)
            ensured.summary = when {
                status.blank && status.readCount > 0 ->
                    context.getString(R.string.ext_blank_detail_on_count, status.readCount)
                status.blank -> context.getString(R.string.ext_blank_detail_on)
                else -> context.getString(R.string.ext_blank_detail_off)
            }
            ensured.setOnPreferenceClickListener {
                showBlankDialog(
                    context,
                    fragment,
                    pkg,
                    user,
                    permGroup,
                    blankFlag,
                    status.blank,
                )
                true
            }
            return
        }

        pref?.let { screen.removePreference(it) }
    }

    private fun showLocationDialog(
        context: Context,
        fragment: AppPermissionFragment,
        pkg: String,
        user: UserHandle,
        permGroup: String,
        places: List<ExtPrivacyBridge.PlaceItem>,
        currentPlaceId: Long,
    ) {
        val labels = Array(places.size + 1) { index ->
            if (index == 0) context.getString(R.string.ext_location_real)
            else places[index - 1].name
        }
        val checked = if (currentPlaceId <= 0L) 0
        else (places.indexOfFirst { it.id == currentPlaceId } + 1).coerceAtLeast(0)
        AlertDialog.Builder(context)
            .setTitle(R.string.ext_location_source)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                if (which == 0) {
                    ExtPrivacyBridge.removeRule(pkg, user.identifier)
                } else {
                    ExtPrivacyBridge.setRule(
                        pkg,
                        user.identifier,
                        places[which - 1].id,
                        ExtPrivacyBridge.DURATION_ALWAYS,
                    )
                }
                update(fragment, pkg, user, permGroup, true)
            }
            .setNeutralButton(R.string.ext_open_virtual_settings) { _, _ ->
                ExtPrivacyBridge.openVirtualSettings(context)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showBlankDialog(
        context: Context,
        fragment: AppPermissionFragment,
        pkg: String,
        user: UserHandle,
        permGroup: String,
        blankFlag: Int,
        currentlyBlank: Boolean,
    ) {
        val options = arrayOf(
            context.getString(R.string.ext_blank_option_on),
            context.getString(R.string.ext_blank_option_off),
        )
        val checked = if (currentlyBlank) 0 else 1
        AlertDialog.Builder(context)
            .setTitle(R.string.ext_blank_detail_title)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                dialog.dismiss()
                val enableBlank = which == 0
                ExtPrivacyBridge.setBlank(pkg, user.identifier, blankFlag, enableBlank)
                update(fragment, pkg, user, permGroup, enableBlank)
            }
            .setNeutralButton(R.string.ext_open_blank_settings) { _, _ ->
                ExtPrivacyBridge.openBlankAppSettings(context, pkg, user.identifier)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
