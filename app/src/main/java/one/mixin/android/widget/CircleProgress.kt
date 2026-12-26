package one.mixin.android.widget

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Paint.Cap
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.view.isVisible
import com.uber.autodispose.android.autoDispose
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.Disposable
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.event.ProgressEvent
import one.mixin.android.extension.dp
import one.mixin.android.extension.sp

class CircleProgress
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : View(context, attrs, defStyleAttr) {
        private val bounds = RectF()
        private val fBounds = RectF()

        private var mObjectAnimatorAngle: ObjectAnimator? = null
        private val mPaint: Paint
        private val mTextPaint: Paint
        private val mBackgroundPaint: Paint
        private val mForkPath: Path
        private val mArrowPath: Path

        private var currentGlobalAngle: Float = 0f
            set(currentGlobalAngle) {
                if (field != currentGlobalAngle) {
                    field = currentGlobalAngle
                    invalidate()
                }
            }
        private val mBorderWidth: Int
        private var isRunning: Boolean = false

        private var mProgress = 0
        private var mMaxProgress = 100
        private var mTextSize = 12.sp
        private val mSize: Int
        private var mShadowColor: Int
        private var mProgressColor: Int
        private var mPlayColor: Int
        private var mBindId: String? = null
        private var arcAngle = 10f
        private var mBorder = false

        private var status = STATUS_LOADING

        @Suppress("unused")
        val progress: Float
            get() = mProgress.toFloat()

        private val cornerRadius by lazy {
            3.dp.toFloat()
        }

        private val drawable: PlayPauseDrawable =
            PlayPauseDrawable().apply {
                callback = this@CircleProgress
                setFirstTimeNotAnimated(true)
            }

        init {
            val a = context.obtainStyledAttributes(attrs, R.styleable.CircleProgress, defStyleAttr, 0)
            mSize = a.getDimensionPixelSize(R.styleable.CircleProgress_size, 40.dp)
            mBorderWidth =
                a.getDimensionPixelSize(
                    R.styleable.CircleProgress_progressWidth,
                    DEFAULT_BORDER_WIDTH.dp,
                )
            mShadowColor = a.getColor(R.styleable.CircleProgress_shadowColor, Color.WHITE)
            mProgressColor = a.getColor(R.styleable.CircleProgress_progressColor, Color.BLUE)
            mPlayColor =
                a.getColor(
                    R.styleable.CircleProgress_playColor,
                    context.getColor(R.color.colorDarkBlue),
                )
            mBorder = a.getBoolean(R.styleable.CircleProgress_border, false)
            mProgress = a.getInt(R.styleable.CircleProgress_mProgress, mProgress)
            mMaxProgress = a.getInt(R.styleable.CircleProgress_maxProgress, mMaxProgress)
            mTextSize = a.getInt(R.styleable.CircleProgress_stringSize, mTextSize)
            a.recycle()

            mPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            mPaint.style = Paint.Style.STROKE
            mPaint.strokeCap = Cap.ROUND
            mPaint.strokeJoin = Paint.Join.ROUND
            mPaint.strokeWidth = mBorderWidth.toFloat()
            mPaint.pathEffect = CornerPathEffect(cornerRadius)
            mPaint.color = mProgressColor
            mBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            mBackgroundPaint.color = mShadowColor

            drawable.colorFilter = PorterDuffColorFilter(mPlayColor, PorterDuff.Mode.MULTIPLY)

            mForkPath = Path()
            mArrowPath = Path()

            mTextPaint = Paint()
            mTextPaint.color = 0xFFACACAC.toInt()
            mTextPaint.textSize = mTextSize.toFloat()
            mTextPaint.textAlign = Paint.Align.CENTER
            mTextPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        private fun start() {
            if (isRunning) {
                return
            }
            isRunning = true
            getObjectAnimatorAngle()?.start()
        }

        private fun stop() {
            if (!isRunning) {
                return
            }
            isRunning = false
            getObjectAnimatorAngle()?.cancel()
            mObjectAnimatorAngle = null
            arcAngle = 10f
            setProgress(0)
            invalidate()
        }

        override fun onVisibilityChanged(
            changedView: View,
            visibility: Int,
        ) {
            if (visibility == VISIBLE && !isRunning) {
                start()
            } else if (visibility == GONE && isRunning) {
                stop()
            }
        }

        private var disposable: Disposable? = null

        override fun onAttachedToWindow() {
            if (disposable == null) {
                disposable =
                    RxBus.listen(ProgressEvent::class.java)
                        .observeOn(AndroidSchedulers.mainThread())
                        .autoDispose(this)
                        .subscribe { event ->
                            if (event.id == mBindId) {
                                if (event.status == STATUS_LOADING) {
                                    setLoading()
                                    val progress =
                                        (event.progress * mMaxProgress).toInt().let {
                                            if (it >= mMaxProgress) {
                                                (mMaxProgress * 0.95).toInt()
                                            } else {
                                                it
                                            }
                                        }
                                    setProgress(progress)
                                } else {
                                    when (event.status) {
                                        STATUS_PAUSE -> {
                                            setPlay()
                                            invalidate()
                                        }
                                        STATUS_PLAY -> {
                                            setPause()
                                            invalidate()
                                        }
                                        else -> {
                                            setPlay()
                                            invalidate()
                                        }
                                    }
                                }
                            } else if (status == STATUS_PAUSE || status == STATUS_PLAY || status == STATUS_ERROR) {
                                if (event.status == STATUS_PAUSE || (event.status == STATUS_PLAY && event.progress == 0f) || event.status == STATUS_ERROR) {
                                    setPlay()
                                    invalidate()
                                }
                            }
                        }
            }
            if (isVisible) {
                getObjectAnimatorAngle()?.resume()
            }
            super.onAttachedToWindow()
        }

        override fun onDetachedFromWindow() {
            disposable?.let {
                if (!it.isDisposed) {
                    it.dispose()
                    disposable = null
                }
            }
            disposable = null
            if (isVisible) {
                mObjectAnimatorAngle?.pause()
            }
            super.onDetachedFromWindow()
        }

        override fun verifyDrawable(who: Drawable): Boolean {
            return who == drawable || super.verifyDrawable(who)
        }

        override fun onSizeChanged(
            w: Int,
            h: Int,
            oldw: Int,
            oldh: Int,
        ) {
            super.onSizeChanged(w, h, oldw, oldh)
            val centerX = w / 2
            val centerY = h / 2
            bounds.set(
                (centerX - mSize / 2).toFloat(),
                (centerY - mSize / 2).toFloat(),
                (centerX + mSize / 2).toFloat(),
                (centerY + mSize / 2).toFloat(),
            )
            fBounds.left = bounds.left + mBorderWidth
            fBounds.right = bounds.right - mBorderWidth
            fBounds.top = bounds.top + mBorderWidth
            fBounds.bottom = bounds.bottom - mBorderWidth
            drawable.setBounds(0, 0, w, h)
            drawable.setSize(w)
        }

        override fun draw(canvas: Canvas) {
            super.draw(canvas)
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), bounds.width() / 2, mBackgroundPaint)
            when (status) {
                STATUS_DOWNLOAD -> {
                    mPaint.style = Paint.Style.STROKE
                    drawDownArrow(canvas)
                    if (mBorder) {
                        canvas.drawArc(fBounds, 0f, 360f, false, mPaint)
                    }
                }
                STATUS_UPLOAD -> {
                    mPaint.style = Paint.Style.STROKE
                    drawUpArrow(canvas)
                    if (mBorder) {
                        canvas.drawArc(fBounds, 0f, 360f, false, mPaint)
                    }
                }
                STATUS_DONE -> {
                    drawDone(canvas)
                }
                STATUS_PLAY -> {
                    drawable.setPause(false)
                    drawable.draw(canvas)
                }
                STATUS_PAUSE -> {
                    drawable.setPause(true)
                    drawable.draw(canvas)
                }
                else -> {
                    when {
                        mProgress < 100 -> {
                            mPaint.style = Paint.Style.FILL
                            drawStop(canvas)
                            mPaint.style = Paint.Style.STROKE
                            drawArc(canvas)
                        }
                        else -> {
                            mPaint.style = Paint.Style.FILL
                            drawStop(canvas)
                            mPaint.style = Paint.Style.STROKE
                            canvas.drawArc(fBounds, 0f, 360f, false, mPaint)
                        }
                    }
                }
            }
        }

        private fun drawStop(canvas: Canvas) {
            canvas.drawRoundRect(
                RectF(
                    fBounds.centerX() - fBounds.width() * 0.16f,
                    fBounds.centerY() - fBounds.height() * 0.16f,
                    fBounds.centerX() + fBounds.width() * 0.16f,
                    fBounds.centerY() + fBounds.height() * 0.16f,
                ),
                cornerRadius,
                0f,
                mPaint,
            )
        }

        private fun drawDownArrow(canvas: Canvas) {
            mForkPath.reset()
            mForkPath.moveTo(fBounds.centerX(), fBounds.centerY() - fBounds.height() * 0.25f)
            mForkPath.lineTo(
                fBounds.centerX(),
                fBounds.centerY() + fBounds.height() * 0.25f - mBorderWidth,
            )
            mForkPath.moveTo(fBounds.centerX() + fBounds.width() * 0.16f, fBounds.centerY())
            mForkPath.lineTo(fBounds.centerX(), fBounds.centerY() + fBounds.height() * 0.25f)
            mForkPath.lineTo(fBounds.centerX() - fBounds.width() * 0.16f, fBounds.centerY())
            canvas.drawPath(mForkPath, mPaint)
        }

        private fun drawUpArrow(canvas: Canvas) {
            mForkPath.reset()
            mForkPath.moveTo(fBounds.centerX(), fBounds.centerY() + fBounds.height() * 0.25f)
            mForkPath.lineTo(
                fBounds.centerX(),
                fBounds.centerY() - fBounds.height() * 0.25f + mBorderWidth,
            )
            mForkPath.moveTo(fBounds.centerX() - fBounds.width() * 0.16f, fBounds.centerY())
            mForkPath.lineTo(fBounds.centerX(), fBounds.centerY() - fBounds.height() * 0.25f)
            mForkPath.lineTo(fBounds.centerX() + fBounds.width() * 0.16f, fBounds.centerY())
            canvas.drawPath(mForkPath, mPaint)
        }

        private fun drawDone(canvas: Canvas) {
            val fontMetrics = mTextPaint.fontMetricsInt
            val baseline = (bounds.bottom + bounds.top - fontMetrics.bottom - fontMetrics.top) / 2
            canvas.drawText("FILE", bounds.centerX(), baseline, mTextPaint)
        }

        private fun drawArc(canvas: Canvas) {
            val startAngle = currentGlobalAngle
            val endAngle = (350 * mProgress / mMaxProgress + 10)
            when {
                endAngle > arcAngle + 100 -> arcAngle += 5
                endAngle > arcAngle + 50 -> arcAngle += 2
                endAngle > arcAngle + 10 -> arcAngle += 1
                else -> arcAngle = endAngle.toFloat()
            }
            currentGlobalAngle = arcAngle
            canvas.drawArc(fBounds, startAngle, arcAngle, false, mPaint)
        }

        @SuppressLint("Recycle")
        private fun getObjectAnimatorAngle(): ObjectAnimator? {
            return mObjectAnimatorAngle ?: ObjectAnimator.ofFloat(this, "CurrentGlobalAngle", 0f, 360f).apply {
                interpolator = ANGLE_INTERPOLATOR
                duration = ANGLE_ANIMATOR_DURATION.toLong()
                repeatMode = ValueAnimator.RESTART
                repeatCount = ValueAnimator.INFINITE
                mObjectAnimatorAngle = this
            }
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            if (visibility == VISIBLE) {
                mObjectAnimatorAngle?.resume()
            } else {
                mObjectAnimatorAngle?.pause()
            }
            super.onWindowVisibilityChanged(visibility)
        }

        fun setColors(
            shadowColor: Int,
            progressColor: Int,
            playColor: Int = progressColor,
            textColor: Int = 0xFFACACAC.toInt(),
        ) {
            var changed = false
            if (mShadowColor != shadowColor) {
                mShadowColor = shadowColor
                mBackgroundPaint.color = shadowColor
                changed = true
            }
            if (mProgressColor != progressColor) {
                mProgressColor = progressColor
                mPaint.color = progressColor
                changed = true
            }
            if (mPlayColor != playColor) {
                mPlayColor = playColor
                drawable.colorFilter = PorterDuffColorFilter(playColor, PorterDuff.Mode.MULTIPLY)
                changed = true
            }
            if (mTextPaint.color != textColor) {
                mTextPaint.color = textColor
                changed = true
            }
            if (changed) {
                invalidate()
            }
        }

        fun setProgress(progress: Int) {
            if (mProgress == progress) return
            mProgress =
                if (progress >= mMaxProgress) {
                    mMaxProgress
                } else {
                    progress
                }
        }

        fun setBindId(id: String?) {
            if (id != mBindId) {
                mBindId = id
                setProgress(0)
            }
        }

        fun setBindOnly(id: String?) {
            if (id != mBindId) {
                mBindId = id
            }
        }

        @Suppress("unused")
        fun getBindId(): String? {
            return mBindId
        }

        private fun setStatus(status: Int) {
            if (this.status == status) return
            this.status = status
            if (status == STATUS_UPLOAD || status == STATUS_DOWNLOAD) {
                stop()
            } else {
                start()
            }
        }

        fun enableLoading(progress: Int = 0) {
            if (status != STATUS_LOADING) {
                setStatus(STATUS_LOADING)
            }
            setProgress(progress)
            if (progress != 0) {
                arcAngle = ((350 * mProgress / mMaxProgress + 10).toFloat())
            }
        }

        fun enableDownload() {
            setStatus(STATUS_DOWNLOAD)
        }

        fun enableUpload() {
            setStatus(STATUS_UPLOAD)
        }

        fun setDone() {
            setStatus(STATUS_DONE)
        }

        fun setPlay() {
            setStatus(STATUS_PLAY)
        }

        fun setPause() {
            setStatus(STATUS_PAUSE)
        }

        fun setLoading() {
            setStatus(STATUS_LOADING)
        }

        companion object {
            private val ANGLE_INTERPOLATOR = LinearInterpolator()
            private const val ANGLE_ANIMATOR_DURATION = 3000
            private const val DEFAULT_BORDER_WIDTH = 3

            /**
             * Downloading or Uploading
             */
            const val STATUS_LOADING = 0
            private const val STATUS_UPLOAD = 1
            private const val STATUS_DOWNLOAD = 2
            const val STATUS_DONE = 3

            const val STATUS_PLAY = 4
            const val STATUS_PAUSE = 5
            const val STATUS_ERROR = 6
        }
    }
