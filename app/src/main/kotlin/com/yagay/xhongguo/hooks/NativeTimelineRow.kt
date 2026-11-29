package com.yagay.xhongguo.hooks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.TimelinePreferences
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** A single 24dp row, shared by feed and series. No native-view scaling,
 * second player, or alternate floating label. Only the middle track seeks. */
internal class NativeTimelineRow(context:Context,private val appearance:TimelinePreferences.Appearance,
    private val onSeek:(Float)->Boolean):View(context) {
    private val density=resources.displayMetrics.density
    private val scaled=resources.displayMetrics.scaledDensity
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create("sans-serif",Typeface.NORMAL)
        strokeCap=Paint.Cap.ROUND
    }
    private var sample:PlaybackTimelineProvider.Sample?=null
    private var drag:Float?=null
    private var awaiting:Float?=null
    private var awaitUntil=0L
    private var trackLeft=0f
    private var trackRight=0f
    private var touchPadding=0f
    private var pointer=-1
    private var consumedDown=-1L
    init {
        tag="XHONGGUO_TIMELINE_ROW"
        isFocusable=true
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
        elevation=4*density
        setLayerType(LAYER_TYPE_SOFTWARE,null)
    }
    fun update(s:PlaybackTimelineProvider.Sample) {
        if(sample?.generation!=s.generation || sample?.videoId!=s.videoId) {
            drag=null;awaiting=null;pointer=-1
        }
        sample=s
        val pending=awaiting
        if(pending!=null && (SystemClock.uptimeMillis()>=awaitUntil ||
            kotlin.math.abs(s.position-PlaybackTimelineProvider.target(s.duration,pending))<=1500L))awaiting=null
        contentDescription="播放进度 "+PlaybackTimelineProvider.format(s.position)+" / "+PlaybackTimelineProvider.format(s.duration)
        invalidate()
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val s=sample ?: return
        paint.typeface=when(appearance.weight) {
            0 -> Typeface.create("sans-serif-light",Typeface.NORMAL)
            2 -> Typeface.create("sans-serif",Typeface.BOLD)
            else -> Typeface.create("sans-serif",Typeface.NORMAL)
        }
        paint.textSize=appearance.font*scaled
        val h=paint.descent()-paint.ascent()
        if(h>height-4*density)paint.textSize*=((height-4*density).coerceAtLeast(1f)/h)
        val total=PlaybackTimelineProvider.format(s.duration)
        val f=drag ?: awaiting ?: (s.position.toDouble()/s.duration).toFloat().coerceIn(0f,1f)
        val current=PlaybackTimelineProvider.format(PlaybackTimelineProvider.target(s.duration,f))
        val margin=appearance.margin*density
        // Reserve the maximum digit width to prevent the track shifting as time changes.
        fun labelWidth():Float {
            val pattern=if(s.duration>=3600000L) "88:88:88" else "88:88"
            return maxOf(paint.measureText(pattern),paint.measureText(current),paint.measureText(total))
        }
        var reserve=labelWidth()
        val effectiveGap=maxOf(appearance.gap.toFloat(),appearance.thumb/2f,appearance.thickness/2f)
        var layout=TimelineBandGeometry.inlineLayout(margin.toInt(),(width-margin).toInt(),reserve,density,effectiveGap)
        while(layout==null && paint.textSize>6*scaled) {
            paint.textSize=(paint.textSize-scaled).coerceAtLeast(6*scaled)
            reserve=labelWidth()
            layout=TimelineBandGeometry.inlineLayout(margin.toInt(),(width-margin).toInt(),reserve,density,effectiveGap)
        }
        if(layout==null) { trackLeft=0f;trackRight=0f;touchPadding=0f;return }
        trackLeft=layout.lineLeft.toFloat();trackRight=layout.lineRight.toFloat()
        touchPadding=minOf(appearance.touch*density, (effectiveGap*density-2*density).coerceAtLeast(0f))
        val cy=height/2f
        val baseline=cy-(paint.ascent()+paint.descent())/2
        paint.style=Paint.Style.FILL
        paint.clearShadowLayer()
        if(appearance.background>0) {
            val inset=minOf(2*density,effectiveGap*density/2)
            paint.color=Color.argb(appearance.background*255/100,0,0,0)
            canvas.drawRoundRect(margin-inset,baseline+paint.ascent(),margin+paint.measureText(current)+inset,baseline+paint.descent(),2*density,2*density,paint)
            canvas.drawRoundRect(width-margin-paint.measureText(total)-inset,baseline+paint.ascent(),width-margin+inset,baseline+paint.descent(),2*density,2*density,paint)
        }
        val rgb=when(appearance.color) { 1->Color.BLACK;2->0xffcccccc.toInt();3->0xffffe2a1.toInt();else->Color.WHITE }
        paint.setShadowLayer(density,0f,density,if(appearance.color==1)Color.WHITE else Color.BLACK)
        paint.color=(rgb and 0x00ffffff) or ((appearance.opacity*255/100) shl 24)
        paint.textAlign=Paint.Align.LEFT
        canvas.drawText(current,margin,baseline,paint)
        paint.textAlign=Paint.Align.RIGHT
        canvas.drawText(total,width-margin,baseline,paint)
        paint.clearShadowLayer()
        paint.strokeWidth=appearance.thickness*density
        paint.color=0x66ffffff
        canvas.drawLine(trackLeft,cy,trackRight,cy,paint)
        val x=trackLeft+(trackRight-trackLeft)*f
        paint.color=Color.WHITE
        if(x>trackLeft)canvas.drawLine(trackLeft,cy,x,cy,paint)
        canvas.drawCircle(x,cy,minOf(appearance.thumb*density/2f,height/2f),paint)
    }
    private fun hit(x:Float,y:Float)=trackRight>trackLeft &&
        x>=trackLeft-touchPadding && x<=trackRight+touchPadding && y>=0 && y<=height
    fun ownsTouch(event:MotionEvent):Boolean {
        if(pointer!=-1 && event.downTime==consumedDown)return true
        if(event.actionMasked!=MotionEvent.ACTION_DOWN)return false
        val loc=IntArray(2);getLocationOnScreen(loc)
        return hit(event.rawX-loc[0],event.rawY-loc[1])
    }
    private fun fraction(x:Float)=((x-trackLeft)/(trackRight-trackLeft).coerceAtLeast(1f)).coerceIn(0f,1f)
    override fun onTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(sample==null || !hit(event.x,event.y))return false
                pointer=event.getPointerId(0);consumedDown=event.downTime
                drag=fraction(event.x)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate();return true
            }
            MotionEvent.ACTION_MOVE -> {
                if(pointer==-1)return false
                val index=event.findPointerIndex(pointer)
                if(index>=0)drag=fraction(event.getX(index))
                invalidate();return true
            }
            MotionEvent.ACTION_UP -> {
                if(pointer==-1)return false
                val f=fraction(event.x)
                pointer=-1;drag=null
                if(onSeek(f)) { awaiting=f;awaitUntil=SystemClock.uptimeMillis()+1600L }
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick();invalidate();return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                if(pointer==-1)return false
                pointer=-1;drag=null;parent?.requestDisallowInterceptTouchEvent(false)
                invalidate();return true
            }
        }
        return pointer!=-1
    }
    override fun performClick():Boolean { super.performClick();return true }
    companion object {
        private fun method(engine:Any):Method? = engine.javaClass.methods.firstOrNull {
            it.name=="seekTo" && it.parameterCount==2 && it.parameterTypes[0]==Int::class.javaPrimitiveType &&
                it.parameterTypes[1].isInterface
        } ?: engine.javaClass.methods.firstOrNull {
            it.name=="seekTo" && it.parameterCount==1 && it.parameterTypes[0]==Int::class.javaPrimitiveType
        }
        fun canSeek(engine:Any)=runCatching { method(engine)!=null }.getOrDefault(false)
        fun seek(engine:Any,s:PlaybackTimelineProvider.Sample,fraction:Float):Boolean {
            if(NativePlaybackSession.engine()!==engine ||
                NativePlaybackSession.generation()!=s.generation ||
                NativePlaybackSession.videoId(engine)!=s.videoId)return false
            return try {
                val m=method(engine) ?: return false
                val target=PlaybackTimelineProvider.target(s.duration,fraction).toInt()
                if(m.parameterCount==2) {
                    val type=m.parameterTypes[1]
                    val listener=Proxy.newProxyInstance(type.classLoader,arrayOf(type)) { proxy,callback,args ->
                        when(callback.name) {
                            "hashCode" -> System.identityHashCode(proxy)
                            "equals" -> proxy===args?.firstOrNull()
                            "toString" -> "XhongguoTimelineSeek"
                            else -> null
                        }
                    }
                    m.invoke(engine,target,listener)
                } else m.invoke(engine,target)
                LogUtil.info("播放时间: 原生跳转 posMs=$target generation=${s.generation}")
                true
            } catch(t:Throwable) {
                LogUtil.warn("播放时间: 原生跳转失败 "+t.javaClass.simpleName)
                false
            }
        }
    }
}
