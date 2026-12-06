package com.yagay.hook;

/** Explicitly distinguish a validated current sample from a lenient display projection.
 * Units are milliseconds. No player read or transport action takes place here. */
public final class PlaybackSample {
    private PlaybackSample(){}
    public static final long MAX_DURATION=86_400_000L;
    public static boolean durationValid(long duration,long minimum){
        return minimum>0 && duration>=minimum && duration<=MAX_DURATION;
    }
    public static boolean exact(long position,long duration){
        return durationValid(duration,1) && position>=0 && position<=duration;
    }
    public static long displayPosition(long position,long duration){
        if(position<0 || position>MAX_DURATION+5000L || (duration>0 && position>duration+5000L))return -1L;
        return duration>0?Math.min(position,duration):position;
    }
    public static boolean speedValid(float speed){
        return Float.isFinite(speed)&&speed>=.25f&&speed<=4f;
    }
}
