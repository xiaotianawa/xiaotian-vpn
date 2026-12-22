package com.xiaotian.vpn.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.FragmentConfigBinding
import com.xiaotian.vpn.databinding.ItemSettingBinding
import com.xiaotian.vpn.util.CollapsingTitle
import com.xiaotian.vpn.util.Prefs
import com.xiaotian.vpn.util.dp
import com.xiaotian.vpn.util.hairline
import com.xiaotian.vpn.vpn.ConfigUpdateScheduler
import com.xiaotian.vpn.vpn.NodeRepository
import com.xiaotian.vpn.vpn.UpdateNotifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 配置：本地线路配置的状态、自动更新间隔、手动更新。 */
class ConfigFragment : Fragment(), NodeRepository.Listener {

    private var _binding: FragmentConfigBinding? = null
    private val b get() = _binding!!

    private lateinit var countRow: ItemSettingBinding
    private lateinit var lastRow: ItemSettingBinding
    private lateinit var nextRow: ItemSettingBinding
    private lateinit var intervalRow: ItemSettingBinding
    private lateinit var nowRow: ItemSettingBinding

    private var wasRefreshing = false
    private var manualPending = false
    private var idsBeforeRefresh: Set<String> = emptySet()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (_binding == null) return@registerForActivityResult
            if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                showNotificationGuide()
            }
            startRefresh()
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentConfigBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        CollapsingTitle(b.scroll, b.largeTitle, b.navBar, b.navLine, b.navTitle).attach()

        val local = addSection(R.string.section_cfg_local)
        countRow = addRow(local, R.drawable.ic_globe, R.string.cfg_count)
        lastRow = addRow(local, R.drawable.ic_update, R.string.cfg_last_update)
        nextRow = addRow(local, R.drawable.ic_event, R.string.cfg_next_update)

        val auto = addSection(R.string.section_cfg_auto)
        intervalRow = addRow(auto, R.drawable.ic_tune, R.string.cfg_interval, chevron = true) {
            showIntervalDialog()
        }

        val manual = addSection(R.string.section_cfg_manual)
        nowRow = addRow(manual, R.drawable.ic_autorenew, R.string.cfg_update_now) {
            if (!NodeRepository.refreshing) askNotificationThenRefresh()
        }

        b.footer.setText(R.string.cfg_footer)

        wasRefreshing = NodeRepository.refreshing
        NodeRepository.addListener(this)
        render()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) render() // 切回这个页面时，“上次更新 / 下次更新”重新算
    }

    override fun onDestroyView() {
        NodeRepository.removeListener(this)
        _binding = null
        super.onDestroyView()
    }

    override fun onNodesChanged() {
        if (_binding == null) return
        val now = NodeRepository.refreshing
        if (wasRefreshing && !now && manualPending) {
            manualPending = false
            val msg = if (NodeRepository.lastRefreshFailed) {
                getString(R.string.cfg_update_failed)
            } else {
                getString(R.string.cfg_update_ok, NodeRepository.nodes.size)
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            if (!NodeRepository.lastRefreshFailed) notifyManualUpdate()
        }
        wasRefreshing = now
        render()
    }

    /** 没有通知权限时先申请；无论结果如何，都继续更新。 */
    private fun askNotificationThenRefresh() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()) showNotificationGuide()
        startRefresh()
    }

    private fun startRefresh() {
        if (NodeRepository.refreshing) return
        manualPending = true
        idsBeforeRefresh = NodeRepository.nodes.mapTo(HashSet()) { it.id }
        NodeRepository.refresh() // 强制刷新：重新下载配置文件，并重测延迟
    }

    /** 系统不再弹权限框时，引导用户去设置里打开（只提示一次）。 */
    private fun showNotificationGuide() {
        val ctx = requireContext()
        val prefs = Prefs.get(ctx)
        if (prefs.getBoolean(Prefs.NOTIF_GUIDE_SHOWN, false)) return
        prefs.edit().putBoolean(Prefs.NOTIF_GUIDE_SHOWN, true).apply()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("开启通知")
            .setMessage("开启通知后，线路配置更新时会在通知栏提醒你。")
            .setPositiveButton("去设置") { _, _ ->
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                )
            }
            .setNegativeButton("暂不", null)
            .show()
    }

    /** 手动更新成功后也发一条系统通知。 */
    private fun notifyManualUpdate() {
        val after = NodeRepository.nodes.mapTo(HashSet()) { it.id }
        UpdateNotifier.notifyUpdated(
            requireContext(),
            NodeRepository.UpdateResult(
                total = after.size,
                added = after.count { it !in idsBeforeRefresh },
                removed = idsBeforeRefresh.count { it !in after }
            )
        )
    }

    // ---------------------------------------------------------------- 显示

    private fun render() {
        val ctx = requireContext()
        val count = NodeRepository.nodes.size
        val updatedAt = NodeRepository.updatedAt

        setValue(countRow, if (count > 0) getString(R.string.cfg_count_value, count) else getString(R.string.cfg_none))
        setValue(lastRow, if (updatedAt > 0) ago(updatedAt) else getString(R.string.cfg_never))
        setValue(nextRow, if (updatedAt > 0) until(NodeRepository.nextUpdateAt()) else "—")
        setValue(intervalRow, getString(R.string.cfg_interval_value, Prefs.updateIntervalMin(ctx)))
        setValue(nowRow, if (NodeRepository.refreshing) getString(R.string.cfg_updating) else "")
    }

    private fun setValue(row: ItemSettingBinding, text: String) {
        row.value.text = text
        row.value.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun ago(ts: Long): String {
        val min = ((System.currentTimeMillis() - ts) / 60_000L).coerceAtLeast(0L)
        return when {
            min < 1 -> getString(R.string.cfg_just_now)
            min < 60 -> getString(R.string.cfg_minutes_ago, min.toInt())
            min < 24 * 60 -> getString(R.string.cfg_hours_ago, (min / 60).toInt())
            else -> SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun until(ts: Long): String {
        val min = (ts - System.currentTimeMillis()) / 60_000L
        return when {
            min <= 0 -> getString(R.string.cfg_due)
            min < 60 -> getString(R.string.cfg_in_minutes, min.toInt())
            else -> getString(R.string.cfg_in_hours, ((min + 30) / 60).toInt())
        }
    }

    // ---------------------------------------------------------------- 更新间隔

    private fun showIntervalDialog() {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(5))
            setText(Prefs.updateIntervalMin(ctx).toString())
            setSelection(text.length)
        }
        val box = FrameLayout(ctx).apply {
            setPadding(ctx.dp(24), ctx.dp(8), ctx.dp(24), 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.cfg_interval_title)
            .setMessage(getString(R.string.cfg_interval_msg, Prefs.MIN_INTERVAL_MIN))
            .setView(box)
            .setPositiveButton(R.string.action_ok, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialog.setOnShowListener {
            // 自己接管“确定”：输入不合法时对话框不关闭
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val v = input.text.toString().toIntOrNull()
                if (v == null || v < Prefs.MIN_INTERVAL_MIN) {
                    input.error = getString(R.string.cfg_interval_error, Prefs.MIN_INTERVAL_MIN)
                    return@setOnClickListener
                }
                val minutes = v.coerceAtMost(Prefs.MAX_INTERVAL_MIN)
                Prefs.get(ctx).edit().putInt(Prefs.UPDATE_INTERVAL_MIN, minutes).apply()
                ConfigUpdateScheduler.schedule(ctx) // 用新周期覆盖旧的后台任务
                render()
                dialog.dismiss()
            }
        }
        dialog.show()
        input.requestFocus()
    }

    // ---------------------------------------------------------------- 列表构建（和“设置”同一套样式）

    private fun addSection(@StringRes header: Int): LinearLayout {
        val ctx = requireContext()
        val headerView = TextView(ctx).apply {
            setText(header)
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.xt_text_secondary))
            setPadding(ctx.dp(16), 0, 0, ctx.dp(6))
        }
        b.groups.addView(
            headerView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = ctx.dp(if (b.groups.childCount == 0) 16 else 24) }
        )
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            clipToOutline = true
        }
        b.groups.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return card
    }

    private fun addRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        chevron: Boolean = false,
        onClick: (() -> Unit)? = null
    ): ItemSettingBinding {
        val ctx = requireContext()
        if (card.childCount > 0) {
            card.addView(
                View(ctx).apply {
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.xt_separator))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ctx.hairline()
                    ).apply { marginStart = ctx.dp(58) }
                }
            )
        }
        val rb = ItemSettingBinding.inflate(layoutInflater, card, false)
        rb.icon.setImageResource(icon)
        rb.title.setText(title)
        rb.chevron.visibility = if (chevron) View.VISIBLE else View.GONE
        if (onClick != null) rb.root.setOnClickListener { onClick() } else rb.root.isClickable = false
        card.addView(rb.root)
        return rb
    }
}
