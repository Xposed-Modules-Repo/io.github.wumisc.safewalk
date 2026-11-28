package io.github.wumisc.safewalk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.Toast

/**
 * 【5.7.19 报平安】确认页：写清「发给谁、发什么」，用户点「发送」才真的发。
 *
 * 为什么不点直接发：这是对外发消息，收信人、内容、位置都得让人先看一眼。
 * 磁贴和功能页入口都落到这一页，语义统一，不存在「磁贴偷偷发出去」的路径。
 *
 * 位置分两步：先拿最后一次定位的坐标（立即可用），再后台反编码出地名
 * （系统 Geocoder 可能慢到几秒，慢就先用坐标，绝不让页面卡住）。
 */
class PeaceReportActivity : Activity() {

    private lateinit var tvTarget: TextView
    private lateinit var tvPreview: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnSend: TextView

    private var target: PeaceReport.Target? = null
    private var userName = ""
    private var coord = ""
    private var address = ""

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_peace_report)
        DiagLog.init(applicationContext)

        tvTarget = findViewById(R.id.tv_target)
        tvPreview = findViewById(R.id.tv_preview)
        tvHint = findViewById(R.id.tv_hint)
        btnSend = findViewById(R.id.btn_send)

        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_cancel).setOnClickListener { finish() }

        EmergencyVault.init(this)
        val card = EmergencyVault.readCard()
        userName = card.name
        target = PeaceReport.pickTarget(card)

        val t = target
        if (t == null) {
            // 没设联系人：不给假的「发送」，直接引去急救卡
            tvTarget.text = "发给：还没有紧急联系人"
            tvHint.text = "报平安要发到急救卡里的紧急联系人。先去急救卡填一位，再回来。"
            btnSend.text = "去急救卡添加"
            btnSend.setOnClickListener {
                startActivity(Intent(this, EmergencyCardActivity::class.java))
                finish()
            }
            tvPreview.text = PeaceReport.message(userName, "", "", System.currentTimeMillis())
            DiagLog.log("[peace] 未配置紧急联系人，引导去急救卡")
            return
        }

        tvTarget.text = "发给：${t.name} ${maskPhone(t.phone)}"
        coord = PeaceReport.lastCoordinate(this)
        render(target = t)

        // 反编码放后台，回来再刷新预览（失败就不写地名，只留坐标）
        Thread {
            val a = PeaceReport.addressOf(this, coord)
            main.post {
                address = a
                if (!isFinishing && !isDestroyed) render(target = t)
            }
        }.start()

        btnSend.setOnClickListener { doSend(t) }
    }

    /** 渲染预览与发送按钮可用态 */
    private fun render(target: PeaceReport.Target) {
        tvPreview.text = PeaceReport.message(userName, address, coord, System.currentTimeMillis())
        btnSend.isEnabled = true
        btnSend.alpha = 1f
        btnSend.text = if (hasSmsPermission()) "发送给 ${target.name}" else "在短信里发送"
        tvHint.text = if (hasSmsPermission()) {
            "点「发送」后短信直接发出，收信人立刻收到。位置来自本机最后一次定位，取不到就只发「我到了」。"
        } else {
            "没有短信发送权限，点下去会跳到短信应用并预填好内容，你在那里点一下发送即可。"
        }
    }

    private fun hasSmsPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.SEND_SMS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun doSend(t: PeaceReport.Target) {
        val msg = PeaceReport.message(userName, address, coord, System.currentTimeMillis())
        val direct = PeaceReport.send(this, t.phone, msg)
        DiagLog.log("[peace] 报平安 → ${maskPhone(t.phone)} direct=$direct coord=" +
                (if (coord.isBlank()) "无" else "有") + " addr=" + (if (address.isBlank()) "无" else "有"))
        Toast.makeText(
            this,
            if (direct) "已发送给 ${t.name}" else "已跳到短信应用，请点发送",
            Toast.LENGTH_SHORT
        ).show()
        finish()
    }

    /** 号码脱敏：确认页只露头尾，避免截屏外泄 */
    private fun maskPhone(p: String): String {
        if (p.length <= 7) return p
        return p.substring(0, 3) + "****" + p.substring(p.length - 4)
    }
}
