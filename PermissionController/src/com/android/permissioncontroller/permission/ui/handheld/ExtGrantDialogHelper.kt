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
import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import com.android.permissioncontroller.R
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity.ALLOW_ALL_BUTTON
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity.ALLOW_BUTTON
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity.ALLOW_FOREGROUND_BUTTON

/**
 * 授权弹窗扩展助手（5.5 虚拟定位「位置来源」与 5.6 空白通行证「给空白数据」）。
 * 所有写入均严格在授予系统权限之前完成，避免瞬间泄露真实数据。
 */
internal class ExtGrantDialogHelper(private val activity: Activity) {
    private var locationRow: LinearLayout? = null
    private var locationValueText: TextView? = null
    private var blankButton: Button? = null

    private var cachedPlaces: List<ExtPrivacyBridge.PlaceItem> = emptyList()
    private var selectedPlaceId: Long = 0L
    private var locationTouched: Boolean = false
    private var currentGroup: String? = null
    private var currentBlankItem: Int = 0

    private fun targetPackage(): String? =
        (activity as? GrantPermissionsActivity)?.extTargetPackage

    private fun targetUserId(): Int =
        (activity as? GrantPermissionsActivity)?.extTargetUserId ?: 0

    private fun isNight(): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun sheetColor(): Int =
        if (isNight()) Color.rgb(36, 39, 44) else Color.WHITE

    private fun textColor(): Int =
        if (isNight()) Color.rgb(241, 242, 245) else Color.rgb(21, 23, 27)

    private fun accentTextColor(): Int =
        if (isNight()) Color.rgb(134, 177, 255) else Color.rgb(23, 97, 224)

    /**
     * 弹窗的底色、图标和文字用视觉规范的固定颜色。系统默认取自壁纸配色，会出现粉底配蓝按钮。
     *
     * 底色只染色、不换背景，圆角和边距仍由系统主题决定。
     */
    fun styleDialog(dialog: View?, icon: ImageView?, message: TextView?, detail: TextView?) {
        dialog?.backgroundTintList = ColorStateList.valueOf(sheetColor())
        icon?.imageTintList = ColorStateList.valueOf(accentTextColor())
        message?.setTextColor(textColor())
        detail?.setTextColor(textColor())
        detail?.setLinkTextColor(accentTextColor())
    }

    /** “精确”“大致”卡片的底色和描边，尺寸和内边距沿用原来的。 */
    fun styleLocationCard(background: Drawable?) {
        val states = background?.mutate() as? StateListDrawable ?: return
        val accent = accentTextColor()
        val outline = if (isNight()) Color.rgb(67, 72, 81) else Color.rgb(217, 220, 228)
        for (i in 0 until states.stateCount) {
            val shape = states.getStateDrawable(i) as? GradientDrawable ?: continue
            if (android.R.attr.state_checked in states.getStateSet(i)) {
                shape.setColor(
                    Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent))
                )
                shape.setStroke(dp(3), accent)
            } else {
                shape.setColor(Color.TRANSPARENT)
                shape.setStroke(dp(2), outline)
            }
        }
    }

    /** “精确”“大致”卡片的文字和勾选图标。 */
    fun styleLocationButtons(views: Array<View?>) {
        val colors =
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accentTextColor(), textColor()),
            )
        for (button in views.filterIsInstance<RadioButton>()) {
            button.setTextColor(colors)
            button.compoundDrawableTintList = colors
        }
    }

    fun attachViews(allowButton: Button?, onBlankClick: () -> Unit) {
        val parent = allowButton?.parent as? ViewGroup ?: return
        val density = activity.resources.displayMetrics.density
        val night = isNight()

        // ① 定位「位置来源」圆角胶囊行（放在按钮组顶部）
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            minimumHeight = (48f * density).toInt()
            setPaddingRelative(
                (14f * density).toInt(),
                0,
                (14f * density).toInt(),
                0,
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(if (night) Color.rgb(52, 56, 63) else Color.rgb(233, 235, 240))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (10f * density).toInt()
            }
            addView(
                TextView(activity).apply {
                    text = activity.getString(R.string.ext_location_source)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(if (night) Color.rgb(241, 242, 245) else Color.rgb(21, 23, 27))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                }
            )
            val valView = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            locationValueText = valView
            addView(valView)
            setOnClickListener { showLocationPicker() }
        }
        parent.addView(row, 0)
        locationRow = row

        // ② 空白通行证「给空白数据」按钮（紧接在「允许」按钮之后）
        val btn = Button(activity).apply {
            text = activity.getString(R.string.ext_blank_grant_button)
            isAllCaps = false
            visibility = View.GONE
            minHeight = 0
            minimumHeight = 0
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            applyPill(
                this,
                if (night) Color.argb(38, 134, 177, 255) else Color.argb(28, 23, 97, 224),
                if (night) Color.argb(66, 134, 177, 255) else Color.argb(51, 23, 97, 224),
                if (night) Color.rgb(134, 177, 255) else Color.rgb(23, 97, 224),
            )
            // 高度和间距直接沿用“允许”按钮
            layoutParams =
                (allowButton.layoutParams as? LinearLayout.LayoutParams)
                    ?.let { LinearLayout.LayoutParams(it) }
                    ?: LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (48f * density).toInt(),
                    )
            setOnClickListener { onBlankClick() }
        }
        val allowIndex = parent.indexOfChild(allowButton)
        parent.addView(btn, if (allowIndex >= 0) allowIndex + 1 else parent.childCount)
        blankButton = btn
    }

    fun update(groupName: String?, hasGrantButton: Boolean) {
        currentGroup = groupName
        val pkg = targetPackage()
        val userId = targetUserId()

        // 位置来源行
        if (groupName == Manifest.permission_group.LOCATION &&
            pkg != null &&
            hasGrantButton &&
            ExtPrivacyBridge.isVirtualLocationOn(activity)
        ) {
            cachedPlaces = ExtPrivacyBridge.getPlaces()
            if (cachedPlaces.isNotEmpty()) {
                if (!locationTouched) {
                    selectedPlaceId = ExtPrivacyBridge.getRulePlaceId(pkg, userId)
                }
                refreshLocationLabel()
                locationRow?.visibility = View.VISIBLE
            } else {
                locationRow?.visibility = View.GONE
            }
        } else {
            locationRow?.visibility = View.GONE
        }

        // 空白通行证按钮
        val blankFlag = ExtPrivacyBridge.blankItemForGroup(groupName)
        currentBlankItem = blankFlag
        if (blankFlag != 0 &&
            pkg != null &&
            hasGrantButton &&
            ExtPrivacyBridge.isBlankPassOn(activity)
        ) {
            val status = ExtPrivacyBridge.getBlankStatus(pkg, userId, blankFlag)
            blankButton?.visibility = if (status.eligible) View.VISIBLE else View.GONE
        } else {
            blankButton?.visibility = View.GONE
        }
    }

    /**
     * 按主次给授权按钮上色：“允许”用主要按钮，其余用次要按钮。
     *
     * 定位弹窗的几个按钮只是范围不同，按视觉规范都用次要按钮，不突出其中任何一个。
     */
    fun styleButtons(groupName: String?, buttons: Array<Button?>) {
        val night = isNight()
        val primary =
            if (groupName == Manifest.permission_group.LOCATION) {
                null
            } else {
                PRIMARY_CANDIDATES.map { buttons[it] }
                    .firstOrNull { it?.visibility == View.VISIBLE }
            }
        for (button in buttons) {
            if (button == null) continue
            if (button === primary) {
                applyPill(
                    button,
                    if (night) Color.rgb(44, 111, 232) else Color.rgb(23, 97, 224),
                    if (night) Color.rgb(34, 89, 189) else Color.rgb(18, 77, 180),
                    Color.WHITE,
                )
            } else {
                applyPill(
                    button,
                    if (night) Color.rgb(52, 56, 63) else Color.rgb(233, 235, 240),
                    if (night) Color.rgb(67, 72, 81) else Color.rgb(217, 220, 228),
                    if (night) Color.rgb(241, 242, 245) else Color.rgb(21, 23, 27),
                )
            }
        }
    }

    /** 几个按钮都用同一种胶囊底色，高度才会一致。底色铺满按钮，间距由布局的外边距决定。 */
    private fun applyPill(button: Button, fill: Int, pressed: Int, textColor: Int) {
        button.background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * activity.resources.displayMetrics.density
                setColor(
                    ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
                        intArrayOf(pressed, fill),
                    )
                )
            }
        button.backgroundTintList = null
        button.stateListAnimator = null
        button.setTextColor(textColor)
    }

    private fun refreshLocationLabel() {
        val tv = locationValueText ?: return
        val night = isNight()
        val match = cachedPlaces.firstOrNull { it.id == selectedPlaceId }
        if (match == null) {
            selectedPlaceId = 0L
            tv.text = activity.getString(R.string.ext_location_real)
            tv.setTextColor(if (night) Color.rgb(162, 168, 179) else Color.rgb(98, 104, 114))
        } else {
            tv.text = activity.getString(R.string.ext_location_virtual_fmt, match.name)
            tv.setTextColor(if (night) Color.rgb(134, 177, 255) else Color.rgb(23, 97, 224))
        }
    }

    private fun showLocationPicker() {
        val labels = Array(cachedPlaces.size + 1) { index ->
            if (index == 0) {
                activity.getString(R.string.ext_location_real)
            } else {
                val p = cachedPlaces[index - 1]
                if (p.info.isNotEmpty()) "${p.name}（${p.info}）" else p.name
            }
        }
        val checked = if (selectedPlaceId <= 0L) {
            0
        } else {
            (cachedPlaces.indexOfFirst { it.id == selectedPlaceId } + 1).coerceAtLeast(0)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.ext_location_picker_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                selectedPlaceId = if (which == 0) 0L else cachedPlaces[which - 1].id
                locationTouched = true
                refreshLocationLabel()
                dialog.dismiss()
            }
            .setNeutralButton(R.string.ext_open_virtual_settings) { _, _ ->
                ExtPrivacyBridge.openVirtualSettings(activity)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.window?.decorView?.backgroundTintList = ColorStateList.valueOf(sheetColor())
        for (which in intArrayOf(AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE)) {
            dialog.getButton(which)?.setTextColor(accentTextColor())
        }
    }

    /** 必须在授予位置权限之前调用。 */
    fun applyLocationBeforeGrant(isOneTime: Boolean) {
        if (currentGroup != Manifest.permission_group.LOCATION) return
        val pkg = targetPackage() ?: return
        if (!ExtPrivacyBridge.isVirtualLocationOn(activity)) return
        val userId = targetUserId()
        if (selectedPlaceId > 0L) {
            ExtPrivacyBridge.setRule(
                pkg,
                userId,
                selectedPlaceId,
                if (isOneTime) ExtPrivacyBridge.DURATION_ONCE else ExtPrivacyBridge.DURATION_ALWAYS,
            )
        } else if (locationTouched) {
            ExtPrivacyBridge.removeRule(pkg, userId)
        }
    }

    /** 必须在授予对应权限之前调用。 */
    fun applyBlankBeforeGrant(): Boolean {
        val pkg = targetPackage() ?: return false
        if (currentBlankItem == 0) return false
        return ExtPrivacyBridge.setBlank(pkg, targetUserId(), currentBlankItem, true)
    }

    private companion object {
        /** 可作为主要按钮的几种“允许”，取第一个显示的 */
        val PRIMARY_CANDIDATES = listOf(ALLOW_BUTTON, ALLOW_ALL_BUTTON, ALLOW_FOREGROUND_BUTTON)
    }
}
