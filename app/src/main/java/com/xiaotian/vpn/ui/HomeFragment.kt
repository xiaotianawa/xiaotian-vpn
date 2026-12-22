package com.xiaotian.vpn.ui

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.FragmentHomeBinding
import com.xiaotian.vpn.databinding.ItemNodeBinding
import com.xiaotian.vpn.databinding.SheetNodesBinding
import com.xiaotian.vpn.util.Latency
import com.xiaotian.vpn.util.Format
import com.xiaotian.vpn.util.CollapsingTitle
import com.xiaotian.vpn.util.setPressScale
import com.xiaotian.vpn.vpn.Node
import com.xiaotian.vpn.vpn.NodeRepository
import com.xiaotian.vpn.vpn.VpnManager
import com.xiaotian.vpn.vpn.VpnState

/** 首页：一键连接、当前线路、实时数据。 */
class HomeFragment : Fragment(), VpnManager.Listener {

    private var _binding: FragmentHomeBinding? = null
    private val b get() = _binding!!

    private val handler = Handler(Looper.getMainLooper())
    private var pulseAnimator: ValueAnimator? = null
    private var spinnerAnimator: ObjectAnimator? = null
    private var lastState: VpnState? = null
    private var iconTint = 0

    private var sheetDialog: BottomSheetDialog? = null
    private var sheet: SheetNodesBinding? = null
    private var sheetSpinner: ObjectAnimator? = null
    private var refreshSpinner: ObjectAnimator? = null
    private var notificationAsked = false

    // VPN 授权：第一次连接时系统会弹“允许建立 VPN 连接”
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) VpnManager.connect()
    }

    // 通知权限（Android 13+）：用于在状态栏显示上传/下载用量。无论允许与否都继续连接。
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestVpnThenConnect()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (_binding == null) return
            updateLive()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        iconTint = 0
        lastState = null
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        CollapsingTitle(b.scroll, b.largeTitle, b.navBar, b.navLine, b.navTitle).attach()

        b.connectButton.setPressScale(0.95f)
        b.connectButton.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            if (VpnManager.state == VpnState.DISCONNECTED) startConnectFlow() else VpnManager.disconnect()
        }
        b.nodeCard.setPressScale(0.98f)
        b.nodeCard.setOnClickListener { showNodeSheet() }

        render(animate = false)
    }

    override fun onStart() {
        super.onStart()
        VpnManager.addListener(this)
        if (!isHidden) resumeLive()
        render(animate = false)
    }

    override fun onStop() {
        pauseLive()
        VpnManager.removeListener(this)
        super.onStop()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (_binding == null) return
        if (hidden) {
            pauseLive()
        } else {
            resumeLive()
            render(animate = false)
        }
    }

    override fun onDestroyView() {
        pauseLive()
        sheetDialog?.dismiss()
        _binding = null
        super.onDestroyView()
    }

    override fun onVpnChanged() {
        if (_binding == null) return
        render(animate = true)
        if (sheetDialog?.isShowing == true) fillSheet() // 线路加载完成 / 延迟刷新
    }

    // ---------------------------------------------------------------- 连接流程

    private fun startConnectFlow() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT >= 33 && !notificationAsked &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationAsked = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        requestVpnThenConnect()
    }

    private fun requestVpnThenConnect() {
        if (_binding == null) return
        val intent = VpnService.prepare(requireContext())
        if (intent != null) vpnPermission.launch(intent) else VpnManager.connect()
    }

    // ---------------------------------------------------------------- 渲染

    private fun render(animate: Boolean) {
        val state = VpnManager.state
        val ctx = requireContext()
        b.nodeName.text = currentLineLabel(state)
        VpnManager.consumeError()?.let {
            Toast.makeText(ctx, getString(R.string.connect_failed, it), Toast.LENGTH_LONG).show()
        }

        if (state != lastState) {
            lastState = state
            val d = if (animate) 260L else 0L
            val primary = ContextCompat.getColor(ctx, R.color.xt_primary)
            val text = ContextCompat.getColor(ctx, R.color.xt_text)
            val white = ContextCompat.getColor(ctx, R.color.xt_on_primary)

            when (state) {
                VpnState.DISCONNECTED -> {
                    b.statusTitle.setText(R.string.status_disconnected)
                    b.statusTitle.setTextColor(text)
                    b.statusSub.setText(R.string.status_sub_idle)
                    b.connectIcon.contentDescription = getString(R.string.status_disconnected)
                    setActiveLayer(false, d)
                    setIconTint(primary, d)
                    setSpinnerVisible(false, d)
                }

                VpnState.CONNECTING -> {
                    b.statusTitle.setText(R.string.status_connecting)
                    b.statusTitle.setTextColor(text)
                    b.connectIcon.contentDescription = getString(R.string.status_connecting)
                    setActiveLayer(false, d)
                    setIconTint(primary, d)
                    setSpinnerVisible(true, d)
                }

                VpnState.CONNECTED -> {
                    b.statusTitle.setText(R.string.status_connected)
                    b.statusTitle.setTextColor(primary)
                    b.connectIcon.contentDescription = getString(R.string.status_connected)
                    setActiveLayer(true, d)
                    setIconTint(white, d)
                    setSpinnerVisible(false, d)
                }
            }
            startAnimators()
        }
        // 放在状态判断外面：连接中途切换线路时 state 不变，提示语也要跟着换
        if (state == VpnState.CONNECTING) {
            b.statusSub.setText(
                if (VpnManager.pickingFastest) R.string.status_sub_picking else R.string.status_sub_connecting
            )
        }
        updateLive()
    }

    /**
     * 首页“当前线路”的文字。自动选择时显示 自动路线“实际节点名”（未连上时只显示 自动路线）；
     * 这只是显示，保存的选择仍然是“自动选择”。
     */
    private fun currentLineLabel(state: VpnState): String {
        val current = VpnManager.currentNode
        if (!current.isAuto) return current.name
        val actual = VpnManager.connectedNode
        return if (state == VpnState.CONNECTED && actual != null) {
            getString(R.string.auto_with_node, actual.name)
        } else {
            getString(R.string.auto_route)
        }
    }

    private fun setActiveLayer(on: Boolean, duration: Long) {
        val target = if (on) 1f else 0f
        if (duration == 0L) {
            b.activeLayer.animate().cancel()
            b.activeLayer.alpha = target
        } else {
            b.activeLayer.animate().alpha(target).setDuration(duration).start()
        }
    }

    private fun setSpinnerVisible(visible: Boolean, duration: Long) {
        val target = if (visible) 1f else 0f
        if (duration == 0L) {
            b.spinner.animate().cancel()
            b.spinner.alpha = target
        } else {
            b.spinner.animate().alpha(target).setDuration(duration).start()
        }
    }

    private fun setIconTint(color: Int, duration: Long) {
        val from = iconTint
        iconTint = color
        if (duration == 0L || from == 0) {
            b.connectIcon.imageTintList = ColorStateList.valueOf(color)
            return
        }
        ValueAnimator.ofArgb(from, color).apply {
            this.duration = duration
            addUpdateListener {
                _binding?.connectIcon?.imageTintList = ColorStateList.valueOf(it.animatedValue as Int)
            }
            start()
        }
    }

    /** 每秒刷新：计时、网速、转发总量、路线延迟。 */
    private fun updateLive() {
        if (VpnManager.state == VpnState.CONNECTED) {
            b.statusSub.text = Format.duration(VpnManager.connectedSeconds())
            val ctx = requireContext()
            val latency = VpnManager.latencyMs
            val testing = VpnManager.latencyTesting
            val latencyText = if (testing) getString(R.string.latency_testing) else Latency.text(ctx, latency)
            val latencyColor = if (testing) ContextCompat.getColor(ctx, R.color.xt_text_secondary) else Latency.color(ctx, latency)
            b.statDown.text = Format.speed(VpnManager.downBps)
            b.statUp.text = Format.speed(VpnManager.upBps)
            // 第三栏：本次转发总量（上传 + 下载）
            b.statLatency.text = Format.traffic(VpnManager.totalForwarded)
            b.statLatency.setTextColor(ContextCompat.getColor(ctx, R.color.xt_text))
            // 路线卡片右侧仍然显示延迟
            b.nodeLatency.text = latencyText
            b.nodeLatency.setTextColor(latencyColor ?: ContextCompat.getColor(ctx, R.color.xt_primary))
        } else {
            b.statDown.text = Format.speed(0)
            b.statUp.text = Format.speed(0)
            b.statLatency.text = Format.traffic(0)
            b.statLatency.setTextColor(ContextCompat.getColor(requireContext(), R.color.xt_text))
            b.nodeLatency.text = ""
        }
    }

    // ---------------------------------------------------------------- 动画

    private fun resumeLive() {
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        startAnimators()
    }

    private fun pauseLive() {
        handler.removeCallbacks(ticker)
        stopAnimators()
    }

    private fun startAnimators() {
        stopAnimators()
        if (_binding == null || isHidden) return
        when (VpnManager.state) {
            VpnState.CONNECTING -> {
                spinnerAnimator = ObjectAnimator.ofFloat(b.spinner, View.ROTATION, 0f, 360f).apply {
                    duration = 1100
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
            }

            VpnState.CONNECTED -> {
                pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 2600
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        val binding = _binding ?: return@addUpdateListener
                        val t = it.animatedFraction
                        applyPulse(binding.pulse1, t)
                        applyPulse(binding.pulse2, (t + 0.5f) % 1f)
                    }
                    start()
                }
            }

            VpnState.DISCONNECTED -> Unit
        }
    }

    private fun stopAnimators() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        spinnerAnimator?.cancel()
        spinnerAnimator = null
        _binding?.let {
            it.pulse1.alpha = 0f
            it.pulse2.alpha = 0f
            it.spinner.rotation = 0f
        }
    }

    /** p ∈ [0,1]：圆圈由内向外扩散并逐渐透明。 */
    private fun applyPulse(view: View, p: Float) {
        val eased = 1f - (1f - p) * (1f - p)
        val scale = 1f + 0.65f * eased
        view.scaleX = scale
        view.scaleY = scale
        view.alpha = 1f - p
    }

    // ---------------------------------------------------------------- 选线路

    private fun showNodeSheet() {
        val dialog = BottomSheetDialog(requireContext())
        val sb = SheetNodesBinding.inflate(layoutInflater)
        sheetDialog = dialog
        sheet = sb

        sb.retryView.setOnClickListener { NodeRepository.load(force = true) }
        sb.refreshBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            NodeRepository.retest() // 只重测延迟，不更新配置（配置更新在“配置”页手动更新）
            fillSheet()
        }
        dialog.setContentView(sb.root)
        dialog.setOnDismissListener {
            sheetSpinner?.cancel()
            sheetSpinner = null
            refreshSpinner?.cancel()
            refreshSpinner = null
            sheetDialog = null
            sheet = null
        }
        fillSheet()
        dialog.show()
        // 线路没加载好（或上次失败）时，进来就触发加载；已经有缓存则什么都不做
        NodeRepository.load()
    }

    /** 根据缓存状态刷新弹窗：加载中只转圈；失败显示重试；有数据就列出线路（缓存在内存里，不会重复请求）。 */
    private fun fillSheet() {
        val sb = sheet ?: return
        val dialog = sheetDialog ?: return
        val ready = NodeRepository.status == NodeRepository.Status.READY && NodeRepository.nodes.isNotEmpty()
        val failed = NodeRepository.status == NodeRepository.Status.ERROR ||
            (NodeRepository.status == NodeRepository.Status.READY && NodeRepository.nodes.isEmpty())

        sb.loadingBox.visibility = if (!ready && !failed) View.VISIBLE else View.GONE
        sb.retryView.visibility = if (failed) View.VISIBLE else View.GONE
        sb.list.visibility = if (ready) View.VISIBLE else View.GONE

        if (!ready && !failed) {
            if (sheetSpinner == null) {
                sheetSpinner = ObjectAnimator.ofFloat(sb.loadingSpinner, View.ROTATION, 0f, 360f).apply {
                    duration = 900
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
            }
        } else {
            sheetSpinner?.cancel()
            sheetSpinner = null
        }

        // 闪电图标：测延迟期间呼吸闪烁，结束后停下并复位
        if (NodeRepository.isTestingAny() || NodeRepository.refreshing) {
            if (refreshSpinner == null) {
                refreshSpinner = ObjectAnimator.ofFloat(sb.refreshBtn, View.ALPHA, 1f, 0.3f).apply {
                    duration = 500
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = LinearInterpolator()
                    start()
                }
            }
        } else if (refreshSpinner != null) {
            refreshSpinner?.cancel()
            refreshSpinner = null
            sb.refreshBtn.alpha = 1f
        }

        sb.list.removeAllViews()
        if (!ready) return

        val current = VpnManager.currentNode
        VpnManager.nodes.forEach { node ->
            val row = ItemNodeBinding.inflate(layoutInflater, sb.list, false)
            row.code.text = node.code
            row.name.text = node.name
            val actual = VpnManager.connectedNode
            row.region.text =
                if (node.isAuto && current.isAuto && VpnManager.state == VpnState.CONNECTED && actual != null && !actual.isAuto) {
                    getString(R.string.auto_current_node, actual.name)
                } else {
                    node.region
                }
            val ms = if (node.isAuto) Latency.UNKNOWN else NodeRepository.latencyOf(node.id) ?: Latency.UNKNOWN
            val secondary = ContextCompat.getColor(requireContext(), R.color.xt_text_secondary)
            if (!node.isAuto && NodeRepository.isTesting(node.id)) {
                // 检测中：测完后会自动换成延迟
                row.latency.text = getString(R.string.latency_testing)
                row.latency.setTextColor(secondary)
            } else {
                row.latency.text = Latency.text(requireContext(), ms)
                row.latency.setTextColor(Latency.color(requireContext(), ms) ?: secondary)
            }
            row.check.visibility = if (node.id == current.id) View.VISIBLE else View.INVISIBLE
            row.root.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                VpnManager.selectNode(node)
                dialog.dismiss()
            }
            sb.list.addView(row.root)
        }
    }
}
