package com.krscripts.core.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Message
import android.text.Spanned
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.google.android.material.color.MaterialColors
import com.krscripts.core.R
import com.krscripts.core.databinding.KrDialogLogBinding
import com.krscripts.core.executor.ShellExecutor
import com.krscripts.core.model.RunnableNode
import com.krscripts.core.model.ShellHandlerBase


class DialogLogFragment : DialogFragment() {
    private var _binding: KrDialogLogBinding? = null
    private val binding get() = _binding!!

    private var running = false
    private var nodeInfo: RunnableNode? = null
    private lateinit var onExit: Runnable
    private lateinit var script: String
    private var params: HashMap<String, String>? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = KrDialogLogBinding.inflate(inflater, container, false)

        val info = nodeInfo
        if (info == null) {
            dismiss()
            return binding.root
        }

        val shellHandler = openExecutor(info)
        val hostActivity = activity
        if (hostActivity != null) {
            ShellExecutor().execute(hostActivity, info, script, onExit, params, shellHandler)
        } else {
            dismiss()
        }

        return binding.root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return Dialog(requireActivity(), com.krscripts.core.R.style.dialog_full_screen)
    }

    private fun openExecutor(nodeInfo: RunnableNode): ShellHandlerBase {
        var forceStopRunnable: Runnable? = null

        binding.btnExit.setOnClickListener {
            fun doExit() {
                if (running) {
                    forceStopRunnable?.run()
                }
                closeView()
            }

            // 长耗时后台任务(如 OTA 强制安装): 脚本仍在运行时『退出』会终止脚本并
            // 关闭日志界面, 用户容易误触导致既看不到日志、后台引擎又可能仍在写入。
            // 界面已不提供『隐藏』, 运行期间强制保持前台; 这里做二次确认防误触。
            if (running && nodeInfo.exitConfirm) {
                DialogHelper.openConfirmAlert(
                    requireContext(),
                    getString(R.string.kr_exit_confirm_title),
                    getString(R.string.kr_exit_confirm_msg),
                    Runnable { doExit() }
                )
            } else {
                doExit()
            }
        }

        binding.btnCopy.setOnClickListener {
            try {
                val myClipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val myClip = ClipData.newPlainText("text", binding.shellOutput.text.toString())
                myClipboard.setPrimaryClip(myClip)
                Toast.makeText(context, getString(R.string.copy_success), Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, getString(R.string.copy_fail), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnExit.visibility =
            if (nodeInfo.interruptable) View.VISIBLE else View.GONE

        if (nodeInfo.title.isNotEmpty()) {
            binding.title.text = nodeInfo.title
        } else {
            binding.title.visibility = View.GONE
        }

        if (nodeInfo.desc.isNotEmpty()) {
            binding.desc.text = nodeInfo.desc
        } else {
            binding.desc.visibility = View.GONE
        }

        binding.actionProgress.isIndeterminate = true
        return MyShellHandler(object : IActionEventHandler {
            override fun onCompleted() {
                running = false

                onExit.run()

                if (_binding != null) {
                    binding.btnExit.visibility = View.VISIBLE
                    binding.actionProgress.visibility = View.GONE
                }

                isCancelable = true
            }

            override fun onSuccess() {
                if (nodeInfo.autoOff) {
                    closeView()
                }
            }

            override fun onStart(forceStop: Runnable?) {
                running = true

                if (_binding != null) {
                    binding.btnExit.visibility =
                        if (nodeInfo.interruptable && forceStop != null) View.VISIBLE else View.GONE
                }
                forceStopRunnable = forceStop
            }

        }, binding.shellOutput, binding.actionProgress)
    }

    @FunctionalInterface
    interface IActionEventHandler {
        fun onStart(forceStop: Runnable?)
        fun onSuccess()
        fun onCompleted()
    }

    class MyShellHandler(
        private var actionEventHandler: IActionEventHandler,
        private var logView: TextView,
        private var shellProgress: ProgressBar
    ) : ShellHandlerBase() {

        private val context: Context = logView.context
        private val errorColor = MaterialColors.getColor(logView, androidx.appcompat.R.attr.colorError)
        private val basicColor = MaterialColors.getColor(logView,androidx.appcompat.R.attr.colorAccent)
        private val scriptColor = MaterialColors.getColor(logView,androidx.appcompat.R.attr.colorAccent)
        private val endColor = MaterialColors.getColor(logView,androidx.appcompat.R.attr.colorPrimary)

        private var hasError = false // 执行过程是否出现错误

        override fun handleMessage(msg: Message) {
            when (msg.what) {
                EVENT_EXIT -> onExit(msg.obj)
                EVENT_START -> onStart(msg.obj)
                EVENT_READ -> onReaderMsg(msg.obj)
                EVENT_READ_ERROR -> onError(msg.obj)
                EVENT_WRITE -> onWrite(msg.obj)
            }
        }

        override fun onReader(msg: Any?) {
            updateLog(msg, basicColor)
        }

        override fun onWrite(msg: Any?) {
            updateLog(msg, scriptColor)
        }

        override fun onError(msg: Any?) {
            hasError = true
            updateLog(msg, errorColor)
        }

        override fun onStart(forceStop: Runnable?) {
            actionEventHandler.onStart(forceStop)
        }

        override fun onProgress(current: Int, total: Int) {
            when (current) {
                -1 -> {
                    shellProgress.visibility = View.VISIBLE
                    shellProgress.isIndeterminate = true
                }
                total -> shellProgress.visibility = View.GONE
                else -> {
                    shellProgress.visibility = View.VISIBLE
                    shellProgress.isIndeterminate = false
                    shellProgress.max = total
                    shellProgress.progress = current
                }
            }
        }

        override fun onStart(msg: Any?) {
            logView.text = ""
        }

        override fun onExit(msg: Any?) {
            updateLog(context.getString(R.string.kr_shell_completed), endColor)
            actionEventHandler.onCompleted()
            if (!hasError) {
                actionEventHandler.onSuccess()
            }
        }

        override fun updateLog(msg: Spanned?) {
            if (msg == null) return
            logView.post {
                logView.append(msg)
                (logView.parent as? ScrollView)?.fullScroll(ScrollView.FOCUS_DOWN)
            }
        }

        /**
         * 输出指定颜色的内容。
         *
         * 覆盖基类实现: 若该行含 ANSI SGR 转义(脚本用 `printf '\033[31m...'` 着色),
         * 解析成逐段 Span; 否则沿用基类的整行着色。见 [ShellHandlerBase.ansiToSpanned]。
         */
        override fun updateLog(msg: Any?, color: Int) {
            if (msg == null) return
            val text = msg.toString()
            val styled = ShellHandlerBase.ansiToSpanned(text, color)
            if (styled != null) {
                updateLog(styled)
            } else {
                super.updateLog(msg, color)
            }
        }
    }

    private fun closeView() {
        try {
            dismiss()
        } catch (_: Exception) {
        }
    }

    private var onDismissRunnable: Runnable? = null
    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        onDismissRunnable?.run()
        onDismissRunnable = null
    }

    companion object {
        fun create(
            nodeInfo: RunnableNode,
            onExit: Runnable,
            onDismiss: Runnable,
            script: String,
            params: HashMap<String, String>?
        ): DialogLogFragment {
            val fragment = DialogLogFragment()
            fragment.nodeInfo = nodeInfo
            fragment.onExit = onExit
            fragment.script = script
            fragment.params = params
            fragment.onDismissRunnable = onDismiss

            return fragment
        }
    }
}