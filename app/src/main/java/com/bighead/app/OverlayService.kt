package com.bighead.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.*
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlayService : Service() {

    private var wm: WindowManager? = null
    private var rootView: View? = null
    private var circleView: CircleOverlayView? = null
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var currentMode = Mode.BIGHEAD
    private val handler = Handler(Looper.getMainLooper())

    enum class Mode { BIGHEAD, DIGTER }

    companion object {
        const val CHANNEL_ID  = "bh_overlay"
        const val NOTIF_ID    = 42
        const val ACTION_STOP = "STOP_BH"

        fun start(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ctx.startForegroundService(i)
            else
                ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(
                Intent(ctx, OverlayService::class.java).apply { action = ACTION_STOP }
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Сначала — уведомление, иначе Android 8+ убьёт сервис
        createChannel()
        startForeground(NOTIF_ID, buildNotif())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // Задержка чтобы foreground успел зарегистрироваться
        handler.postDelayed({ safeInflate() }, 100)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { cleanup(); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        handler.removeCallbacksAndMessages(null)
        safeRemove(rootView)
        safeRemove(circleView)
        rootView = null
        circleView = null
    }

    private fun safeRemove(v: View?) {
        try { if (v != null && v.isAttachedToWindow) wm?.removeView(v) } catch (_: Exception) {}
    }

    // ── Создаём окна ─────────────────────────────────────────────────────────

    private fun safeInflate() {
        try {
            inflateCircle()
            inflatePanel()
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun windowType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun inflateCircle() {
        circleView = CircleOverlayView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        circleView!!.visibility = View.INVISIBLE
        wm!!.addView(circleView, lp)
    }

    private fun inflatePanel() {
        rootView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 40; y = 180 }

        wm!!.addView(rootView, lp)

        rootView!!.alpha = 0f
        rootView!!.scaleX = 0.8f
        rootView!!.scaleY = 0.8f
        rootView!!.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(350)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()

        bindPanelViews(lp)
    }

    // ── Привязка кнопок и слайдеров ──────────────────────────────────────────

    private fun bindPanelViews(lp: WindowManager.LayoutParams) {
        val root        = rootView ?: return
        val dragHandle  = root.findViewById<View>(R.id.dragHandle)
        val btnBigHead  = root.findViewById<TextView>(R.id.btnBigHead)
        val btnDigter   = root.findViewById<TextView>(R.id.btnDigter)
        val bigCont     = root.findViewById<View>(R.id.bigheadSliderContainer)
        val digCont     = root.findViewById<View>(R.id.digterSliderContainer)
        val seekDig     = root.findViewById<SeekBar>(R.id.digterSlider)
        val btnClose    = root.findViewById<View>(R.id.btnOverlayClose)

        btnClose.setOnClickListener { cleanup(); stopSelf() }

        // Drag
        dragHandle.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragOffsetX = ev.rawX - lp.x
                    dragOffsetY = ev.rawY - lp.y
                    root.animate().scaleX(1.03f).scaleY(1.03f).setDuration(80).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (ev.rawX - dragOffsetX).toInt().coerceAtLeast(0)
                    lp.y = (ev.rawY - dragOffsetY).toInt().coerceAtLeast(0)
                    try { wm?.updateViewLayout(root, lp) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    root.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(OvershootInterpolator(2f)).start()
                    true
                }
                else -> false
            }
        }

        // Переключатели
        btnBigHead.setOnClickListener {
            if (currentMode == Mode.BIGHEAD) return@setOnClickListener
            currentMode = Mode.BIGHEAD
            highlight(btnBigHead, btnDigter)
            revealView(bigCont); hideView(digCont); hideCircle()
        }
        btnDigter.setOnClickListener {
            if (currentMode == Mode.DIGTER) return@setOnClickListener
            currentMode = Mode.DIGTER
            highlight(btnDigter, btnBigHead)
            revealView(digCont); hideView(bigCont); showCircle()
        }

        // Ползунок окружности
        seekDig.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) { circleView?.setRadius(p) }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        circleView?.setRadius(40)
    }

    // ── Анимации ─────────────────────────────────────────────────────────────

    private fun highlight(on: TextView, off: TextView) {
        on.setBackgroundResource(R.drawable.toggle_selected)
        on.setTextColor(0xFFFFFFFF.toInt())
        off.setBackgroundResource(R.drawable.toggle_unselected)
        off.setTextColor(0xFF5C647E.toInt())
        on.animate().scaleX(1.05f).scaleY(1.05f).setDuration(80).withEndAction {
            on.animate().scaleX(1f).scaleY(1f).setDuration(130)
                .setInterpolator(OvershootInterpolator(2f)).start()
        }.start()
    }

    private fun revealView(v: View) {
        v.visibility = View.VISIBLE; v.alpha = 0f; v.translationY = -14f
        v.animate().alpha(1f).translationY(0f).setDuration(260)
            .setInterpolator(AccelerateInterpolator(0.8f)).start()
    }

    private fun hideView(v: View) {
        if (v.visibility == View.GONE) return
        v.animate().alpha(0f).translationY(-10f).setDuration(190)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction { v.visibility = View.GONE }.start()
    }

    private fun showCircle() {
        circleView?.apply {
            visibility = View.VISIBLE; alpha = 0f; scaleX = 0.4f; scaleY = 0.4f
            animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(380).setInterpolator(OvershootInterpolator(1.1f)).start()
        }
    }

    private fun hideCircle() {
        circleView?.apply {
            animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(220)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction { visibility = View.INVISIBLE }.start()
        }
    }

    // ── Уведомление ──────────────────────────────────────────────────────────

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "BigHead",
            NotificationManager.IMPORTANCE_LOW).apply {
            description = "Оверлей активен"
            setShowBadge(false)
        }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(ch)
    }

    private fun buildNotif(): Notification {
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BigHead активен")
            .setContentText("Панель работает поверх приложений")
            .setSmallIcon(R.drawable.ic_launch)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .addAction(R.drawable.ic_close, "Остановить", stopPi)
            .build()
    }
}
