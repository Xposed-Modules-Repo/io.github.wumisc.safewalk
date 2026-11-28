package io.github.wumisc.safewalk

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 【5.7.19 报平安】控制中心磁贴：锁屏下拉就能点，一下进入确认页。
 *
 * 磁贴**不直接发短信**：点下去只是把确认页拉到前台（收信人、位置、内容都摆在那），
 * 用户看清再点「发送」。理由很简单 —— 磁贴是容易误触的位置，
 * 一次误触就等于给家人发一条假消息，这种代价不该由「方便」来换。
 *
 * 锁屏时先走 [unlockAndRun]：从锁屏直接拉起 Activity 在 Android 14+ 会被拦，
 * 官方给的路径是解锁后再执行。
 */
class PeaceTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        DiagLog.init(applicationContext)
        DiagLog.log("[tile] 报平安磁贴已添加")
        refreshTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    /** 磁贴永远是「可点」状态：它不是开关，是入口 */
    private fun refreshTile() {
        try {
            val tile = qsTile ?: return
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.tile_peace_label)
            tile.contentDescription = "报平安：把「我到了」和位置发给紧急联系人"
            tile.updateTile()
        } catch (_: Throwable) {
        }
    }

    override fun onClick() {
        super.onClick()
        DiagLog.log("[tile] 报平安磁贴被点开")
        val intent = Intent(this, PeaceReportActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val locked = try {
            (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        } catch (_: Throwable) {
            false
        }
        if (locked) {
            unlockAndRun { collapseToConfirm(intent, pi) }
        } else {
            collapseToConfirm(intent, pi)
        }
    }

    /**
     * 收起面板并拉起确认页。
     *
     * `startActivityAndCollapse(PendingIntent)` 从 API 34 才有，本应用 minSdk 33，
     * 所以按版本分流：34+ 走 PendingIntent 版本（新系统要求），33 走旧的 Intent 版本。
     * 个别 ROM 两版都拦，兜底直接 startActivity，页面照样能到。
     */
    // 33 只有废弃的 Intent 版本可用，34+ 才走 PendingIntent 版本；这是官方给的两条路。
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun collapseToConfirm(intent: Intent, pi: PendingIntent) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (t: Throwable) {
            DiagLog.log("[tile] startActivityAndCollapse 失败: ${t.javaClass.simpleName}")
            try {
                startActivity(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
