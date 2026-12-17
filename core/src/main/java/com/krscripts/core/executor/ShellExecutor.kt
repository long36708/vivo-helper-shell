package com.krscripts.core.executor

import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.krscripts.core.model.RunnableNode
import com.krscripts.core.model.RunnableNode.Companion.shellModeBgTask
import com.krscripts.core.model.ShellHandlerBase
import java.io.DataOutputStream
import java.util.UUID


/**
 * Created by Hello on 2018/04/01.
 * Refactor by buylan on 2026/07/23.
 */
class ShellExecutor {
    private var started = false
    private val sessionTag = "kr_" + UUID.randomUUID()
    private fun killProcess(context: Context?) {
        // 旧实现 `kill -s 1 $(pgrep -f $sessionTag)` 只命中 argv 带 sessionTag 的
        // executor.sh 包装壳; 真正干活的脚本是 action <set> 里 `sh "$START_DIR/..."`
        // 起的子进程(如 vivo_ota.sh), argv 不含 tag, pgrep 匹配不到 —— 点『退出』后
        // 包装壳被杀(界面显示"脚本运行结束"), 子进程却成孤儿继续在后台把安装跑完,
        // 且脚本的 EXIT 清理(还原 patch 过的 update_engine / 释放安装锁)也不会执行。
        // 现递归收集 tagged 进程的全部后代, 一并 SIGHUP。
        val tag = sessionTag
        val script = """
            all=""
            q="${'$'}(pgrep -f '$tag' 2>/dev/null)"
            while [ -n "${'$'}q" ]; do
              nq=""
              for p in ${'$'}q; do
                case " ${'$'}all " in *" ${'$'}p "*) continue ;; esac
                all="${'$'}all ${'$'}p"
                for d in /proc/[0-9]*; do
                  st="${'$'}(cat "${'$'}d/stat" 2>/dev/null)" || continue
                  rest="${'$'}{st#*) }"
                  set -- ${'$'}rest
                  [ "${'$'}2" = "${'$'}p" ] && nq="${'$'}nq ${'$'}{d#/proc/}"
                done
              done
              q="${'$'}nq"
            done
            [ -n "${'$'}all" ] && kill -s 1 ${'$'}all 2>/dev/null
        """.trimIndent()
        ScriptEnvironment.executeResultRoot(context!!, script, null)
    }

    fun execute(
        context: Context?,
        nodeInfo: RunnableNode,
        cmd: String?,
        onExit: Runnable?,
        params: HashMap<String, String>?,
        shellHandlerBase: ShellHandlerBase
    ): Process? {
        if (started) {
            return null
        }

        val process = ScriptEnvironment.runtime
        if (process == null) {
            Toast.makeText(context, "未能启动命令行进程", Toast.LENGTH_SHORT).show()
            onExit?.run()
        } else {
            val forceStopRunnable: Runnable? =
                if (nodeInfo.interruptable || nodeInfo.shell == shellModeBgTask)
                    Runnable {
                        killProcess(context)
                        process.inputStream.runCatching { close() }
                        process.outputStream.runCatching { close() }
                        process.errorStream.runCatching { close() }

                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                process.destroyForcibly()
                            } else {
                                process.destroy()
                            }
                        } catch (ex: Exception) {
                            Log.e("KrScriptError", "" + ex.message)
                        }
                    }
                else null
            SimpleShellWatcher().setHandler(context!!, process, shellHandlerBase, onExit)

            val outputStream = process.outputStream
            val dataOutputStream = DataOutputStream(outputStream)
            try {
                shellHandlerBase.sendMessage(
                    shellHandlerBase.obtainMessage(
                        ShellHandlerBase.EVENT_START,
                        "shell@android:\n"
                    )
                )
                shellHandlerBase.sendMessage(
                    shellHandlerBase.obtainMessage(
                        ShellHandlerBase.EVENT_START,
                        cmd + "\n\n"
                    )
                )

                shellHandlerBase.onStart(forceStopRunnable)

                dataOutputStream.writeBytes("sleep 0.2;\n")

                ScriptEnvironment.executeShell(
                    context,
                    dataOutputStream,
                    cmd,
                    params,
                    nodeInfo,
                    sessionTag
                )
            } catch (_: Exception) {
                process.destroy()
            }
            started = true
        }
        return process
    }
}
