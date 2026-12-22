package com.xiaotian.vpn.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.FragmentProfileBinding
import com.xiaotian.vpn.databinding.ItemSettingBinding
import com.xiaotian.vpn.util.Links
import com.xiaotian.vpn.util.Prefs
import com.xiaotian.vpn.util.RoutingMode
import com.xiaotian.vpn.vpn.VpnManager
import com.xiaotian.vpn.util.CollapsingTitle
import com.xiaotian.vpn.util.dp
import com.xiaotian.vpn.util.hairline

/** 设置：“设置”风格的分组列表（连接 / 更多）。 */
class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val b get() = _binding!!

    /** 列表里的一行。prefKey 不为空 = 开关行（状态存在 SharedPreferences）。 */
    private class Row(
        @DrawableRes val icon: Int,
        @StringRes val title: Int,
        val value: String? = null,
        val chevron: Boolean = true,
        val clickable: Boolean = true,
        val prefKey: String? = null,
        val onClick: (() -> Unit)? = null
    ) {
        /** 右侧的值文字，选项改变后用来刷新。 */
        var valueView: TextView? = null
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        CollapsingTitle(b.scroll, b.largeTitle, b.navBar, b.navLine, b.navTitle).attach()

        lateinit var modeRow: Row
        modeRow = Row(
            R.drawable.ic_tune, R.string.row_mode, modeName(),
            onClick = { chooseMode(modeRow) }
        )
        addSection(
            R.string.section_connection, listOf(
                Row(
                    R.drawable.ic_autorenew, R.string.row_auto_connect,
                    chevron = false, prefKey = Prefs.AUTO_CONNECT
                ),
                Row(
                    R.drawable.ic_apps, R.string.row_per_app,
                    onClick = { PerAppActivity.start(requireContext()) }
                ),
                modeRow
            )
        )
        addSection(
            R.string.section_more, listOf(
                Row(R.drawable.ic_share, R.string.row_share, onClick = { ShareSheet.show(requireContext()) }),
                Row(
                    R.drawable.ic_update, R.string.row_update, versionName(),
                    onClick = { UpdateDialog.check(requireActivity() as AppCompatActivity, manual = true) }
                ),
                Row(
                    R.drawable.ic_help, R.string.row_help,
                    onClick = { openInApp(Links.FAQ, R.string.row_help) }
                ),
                Row(
                    R.drawable.ic_signal, R.string.row_node_status,
                    onClick = { openInApp(Links.NODE_STATUS, R.string.row_node_status) }
                ),
                Row(
                    R.drawable.ic_code, R.string.row_open_source,
                    onClick = { openInSystemBrowser(Links.OPEN_SOURCE) }
                ),
                Row(
                    R.drawable.ic_globe, R.string.row_official,
                    onClick = { openInApp(Links.OFFICIAL, R.string.row_official) }
                )
            )
        )

        b.footer.text = getString(R.string.footer_version, versionName())
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    // ---------------------------------------------------------------- 列表构建

    private fun addSection(@StringRes header: Int, rows: List<Row>) {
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
            ).apply { topMargin = ctx.dp(24) }
        )

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            clipToOutline = true
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) card.addView(divider())
            card.addView(createRow(row, card))
        }
        b.groups.addView(
            card,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun divider(): View {
        val ctx = requireContext()
        return View(ctx).apply {
            setBackgroundColor(ContextCompat.getColor(ctx, R.color.xt_separator))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ctx.hairline()
            ).apply { marginStart = ctx.dp(58) } // 16 + 30 + 12：和文字左对齐
        }
    }

    private fun createRow(row: Row, parent: ViewGroup): View {
        val rb = ItemSettingBinding.inflate(layoutInflater, parent, false)
        rb.icon.setImageResource(row.icon)
        rb.title.setText(row.title)
        row.valueView = rb.value

        if (row.value != null) {
            rb.value.text = row.value
            rb.value.visibility = View.VISIBLE
        }

        if (row.prefKey != null) {
            val prefs = Prefs.get(requireContext())
            rb.chevron.visibility = View.GONE
            rb.toggle.visibility = View.VISIBLE
            rb.toggle.setOn(prefs.getBoolean(row.prefKey, false), animate = false)
            rb.toggle.onCheckedChange = { on ->
                prefs.edit().putBoolean(row.prefKey, on).apply()
            }
            rb.root.setOnClickListener { rb.toggle.toggle() }
        } else {
            rb.chevron.visibility = if (row.chevron) View.VISIBLE else View.GONE
            if (row.clickable) rb.root.setOnClickListener { row.onClick?.invoke() ?: comingSoon() }
        }
        return rb.root
    }

    private fun modeName(): String = getString(
        if (RoutingMode.isGlobal(requireContext())) R.string.row_mode_global else R.string.row_mode_value
    )

    private fun chooseMode(row: Row) {
        val ctx = requireContext()
        val names = arrayOf<CharSequence>(getString(R.string.row_mode_value), getString(R.string.row_mode_global))
        val current = if (RoutingMode.isGlobal(ctx)) 1 else 0
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.row_mode)
            .setSingleChoiceItems(names, current) { dialog, which ->
                dialog.dismiss()
                if (which != current) {
                    RoutingMode.setGlobal(ctx, which == 1)
                    row.valueView?.text = names[which]
                    VpnManager.reconnect()
                }
            }
            .show()
    }

    /** 用内置浏览器打开 */
    private fun openInApp(url: String, @StringRes title: Int) {
        WebActivity.start(requireContext(), url, getString(title))
    }

    /** 用系统默认浏览器打开 */
    private fun openInSystemBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    private fun comingSoon() {
        Toast.makeText(requireContext(), R.string.coming_soon, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = try {
        val ctx = requireContext()
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0"
    } catch (e: Exception) {
        "1.0"
    }
}
