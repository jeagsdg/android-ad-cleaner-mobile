package app.clearscreen;

import org.junit.Test;
import static org.junit.Assert.*;

public class SwipeCaptionTest {
    private final SwipeCaption.Watch watch=new SwipeCaption.Watch();

    @Test public void longCountdownNeedsTwoFreshReadyFramesAfterUnlock(){
        watch.start(0);
        for(int remaining=35;remaining>0;remaining--){
            long now=1000L*(35-remaining);
            assertTrue(watch.active(now));
            assertFalse(watch.update(SwipeCaption.WAIT-remaining,now));
            assertEquals(remaining>=7?1930:remaining>=4?1080:535,watch.interval());
        }
        assertFalse(watch.update(1,35000));
        assertTrue(watch.update(1,35535));
    }

    @Test public void frozenAlternatingAndUnknownClocksDoNotRunForever(){
        for(int locked:new int[]{SwipeCaption.WAIT-15,SwipeCaption.WAIT,0}){
            watch.start(0);
            for(int t=0;t<8000;t+=500)assertFalse(watch.update(locked,t));
            assertFalse(watch.active(6500));
        }
        watch.start(0);
        for(int t=0;t<10000;t+=1000)assertFalse(watch.update(t%2000==0?-9:-8,t));
        assertFalse(watch.active(7000));
        assertFalse(watch.update(1,8500));
        assertFalse(watch.update(1,9035));
    }

    @Test public void aSingleMissingDigitDoesNotEndALongerCountdown(){
        watch.start(0);
        for(int n=17;n>0;n--)assertFalse(watch.update(SwipeCaption.WAIT-(n==15?1:n),1000L*(17-n)));
        assertFalse(watch.update(1,17000));
        assertTrue(watch.update(1,17535));
    }

    @Test public void freshCardNeedsItsOwnTwoIdenticalReadyFrames(){
        watch.start(10);
        assertFalse(watch.update(2,100));
        watch.start(500);
        assertFalse(watch.update(2,650));
        assertFalse(watch.update(0,1190));
        assertFalse(watch.update(2,1800));
        assertFalse(watch.update(3,2400));
        assertFalse(watch.update(3,2480));
        assertFalse(watch.update(3,4450));
        assertTrue(watch.update(3,5000));
    }
}
