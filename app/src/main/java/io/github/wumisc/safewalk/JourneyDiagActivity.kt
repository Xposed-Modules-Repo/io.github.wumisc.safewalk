package io.github.wumisc.safewalk

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

/**
 * 【5.7.24 行程信号诊断】把 145 之前只能猜的东西摊开给用户看，也给自己看。
 *
 * 页面只做三件事：显示本机最近 50 条、连同 diag.log 上报、清空本地记录。
 * 上报复用已有的 [DiagUploader]：额度闸、10 分钟冷却、脱敏都在那一层，
 * 这里不另开一条上传通道。
 */
class JourneyDiagActivity : Activity() {

    private lateinit var tvDiag: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_journey_diag)

        tvDiag = findViewById(R.id.tv_diag)
        findViewById<TextView>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.btn_upload).setOnClickListener { upload() }
        findViewById<Button>(R.id.btn_clear).setOnClickListener {
            JourneySignalLog.clear(this)
            refresh()
            Toast.makeText(this, "已清空本机记录", Toast.LENGTH_SHORT).show()
        }
        refresh()
    }

    private fun refresh() {
        tvDiag.text = JourneySignalLog.pretty(this)
    }

    /**
     * 上报前先看同意状态：诊断日志的开关在关于页，这里不替用户打开。
     * 文案直接指路，避免「点了没反应」。
     */
    private fun upload() {
        if (!DiagUploader.hasConsented(this)) {
            Toast.makeText(this, "请先在「关于」页打开上传诊断日志", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "正在上报…", Toast.LENGTH_SHORT).show()
        DiagUploader.upload(this, "行程信号诊断", object : DiagUploader.Callback {
            override fun onResult(ok: Boolean, message: String) {
                Toast.makeText(this@JourneyDiagActivity, message, Toast.LENGTH_LONG).show()
                if (ok) refresh()
            }
        })
    }
}
