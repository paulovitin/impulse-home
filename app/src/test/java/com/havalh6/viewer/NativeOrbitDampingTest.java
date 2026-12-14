package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeOrbitDampingTest {
    @Test public void coastingEndsAtTheRequestedAngleAndPan() {
        NativeOrbitDamping motion = new NativeOrbitDamping();
        motion.drag(144,-72,false,1920,720);
        motion.drag(192,36,true,1920,720);
        float yaw=0,pitch=0,x=0,y=0;
        for (int i=0;i<100 && motion.active();i++) {
            motion.advance();
            if (i==0) assertEquals(-72*.08,motion.yaw,1e-5);
            yaw+=motion.yaw;
            pitch+=motion.pitch;
            x+=motion.panX;
            y+=motion.panY;
        }
        assertFalse(motion.active());
        assertEquals(-72,yaw,.0001);
        assertEquals(-36,pitch,.0001);
        assertEquals(.1,x,.00001);
        assertEquals(.05,y,.00001);
    }

    @Test public void orbitKeepsTheDisplayedRadiusAndConsumesPinchesOnce() {
        NativeOrbitDamping motion = new NativeOrbitDamping();
        motion.drag(-180, 72, false, 1920, 720);
        motion.advance();
        assertTrue(motion.pendingFrame());
        assertEquals(16.75, motion.takeDistance(16.75, 5, false), .00001);
        assertFalse(motion.pendingFrame());
        // Two moves can arrive before the next render. Each updates the span ratio.
        motion.scaleDistance(120f / 150f);
        motion.scaleDistance(150f / 180f);
        motion.advance();
        assertEquals(10, motion.takeDistance(15, 5, false), .00001);
        motion.advance();
        assertEquals(10, motion.takeDistance(10, 5, false), .00001);
        motion.scaleDistance(.01f);
        assertEquals(2, motion.takeDistance(10, 5, false), .00001);
        motion.scaleDistance(100);
        assertEquals(120, motion.takeDistance(10, 5, false), .00001);
        motion.scaleDistance(.5f);
        motion.cancel();
        assertEquals(10, motion.takeDistance(10, 5, false), .00001);
    }

    @Test public void reversingBeforeRenderKeepsThePreviousPinchLimit() {
        NativeOrbitDamping motion = new NativeOrbitDamping();
        motion.scaleDistance(.1f);
        motion.scaleDistance(3f);
        assertEquals(6, motion.takeDistance(5, 5, false), .00001);
        motion.scaleDistance(20);
        motion.scaleDistance(.5f);
        assertEquals(60, motion.takeDistance(10, 5, false), .00001);
        motion.scaleDistance(.1f);
        assertEquals(1, motion.takeDistance(10, 5, true), .00001);
    }

    @Test public void orbitMatchesPointerMoveThenEachWebAnimationTick() {
        NativeOrbitDamping motion = new NativeOrbitDamping();
        motion.drag(-180,72,false,1920,720);
        motion.advance(); // pointermove
        double yaw = motion.yaw, pitch = motion.pitch;
        for (int frame=1; frame<=55; frame++) {
            motion.advance();
            yaw += motion.yaw;
            pitch += motion.pitch;
            double traveled = 1 - Math.pow(.92,1 + frame);
            assertEquals(90 * traveled,yaw,.00002);
            assertEquals(36 * traveled,pitch,.00002);
        }
    }

    @Test public void canceledMotionIgnoresInvalidMoves() {
        NativeOrbitDamping b = new NativeOrbitDamping();
        b.drag(-100,0,false,1920,720);
        b.advance();
        b.cancel();
        b.drag(Float.NaN,1,false,1920,720);
        b.drag(1,1,true,0,0);
        assertFalse(b.active());
        assertEquals(0,b.yaw,0);
    }

    @Test public void returningFromOrthoUsesTheSameBoundsAsTheNextPointerMove() {
        for (double length : new double[]{4.65,5,5.2}) {
            for (float scale : new float[]{1f/12,2f/3,16}) {
                NativeOrbitDamping gesture = new NativeOrbitDamping();
                gesture.scaleDistance(scale);
                double projection = gesture.takeDistance(16.746332,length,true);
                assertEquals(16.746332 * scale,projection,.00001);
                double expected = scale<.1 ? .4*length : scale>1 ? 24*length : projection;
                double shown = NativeOrbitDamping.perspectiveDistance(projection,length);
                assertEquals(expected,shown,.00001);
                gesture.drag(36,-18,true,1920,720);
                gesture.advance();
                assertEquals(shown,gesture.takeDistance(shown,length,false),.00001);
            }
        }
    }

    @Test public void offCenterPinchMatchesOrbitControlsBeforeAndAfterFrame() {
        for (boolean ortho : new boolean[]{false,true}) {
            NativeOrbitDamping m = new NativeOrbitDamping();
            // Two pointer moves before one render, span 40 -> 80 -> 160.
            m.move(20,0,true,1920,720,.5f,10,5,ortho);
            m.advance();
            assertEquals(ortho ? 1.6 : 3.2, m.framePanX*1920, .00001);
            m.move(40,0,true,1920,720,.5f,10,5,ortho);
            m.advance();
            assertEquals(ortho ? 9.344 : 18.688, m.framePanX*1920, .00001);
            m.advance();
            assertEquals(ortho ? 14.99648 : 29.99296, m.framePanX*1920, .00001);
            assertEquals(2.5, m.takeDistance(10,5,ortho), .00001);
            assertEquals(0, m.framePanX, 0);
            m.advance();
            assertTrue(m.framePanX > 0);
            m.cancel();
            assertEquals(0, m.framePanX, 0);
        }
    }

    @Test public void pinchUsesActualClampedRadius() {
        NativeOrbitDamping m = new NativeOrbitDamping();
        m.move(0,20,true,1920,720,.1f,3,5,false);
        m.advance();
        assertEquals(2.4,m.framePanY*720,.00001);
    }

    @Test public void rejectedFramesPreserveTheSubmittedOrbitCurve() {
        NativeOrbitDamping motion = new NativeOrbitDamping();
        motion.drag(-180,72,false,1920,720);
        motion.advance(); // pointer move
        double yaw = motion.yaw, pitch = motion.pitch;
        for (int frame=1; frame<=55; frame++) {
            // GT capture lost eleven ticks through frame 39, starting at 25.
            int skips = frame==25 || frame==37 ? 1 : frame==36 ? 3 :
                    frame==35 || frame==38 || frame==39 ? 2 : 0;
            for (int attempt=0; attempt<=skips; attempt++) {
                if (motion.prepareTick()) {
                    motion.advance();
                    yaw += motion.yaw;
                    pitch += motion.pitch;
                }
            }
            motion.frameSubmitted();
            double traveled = 1 - Math.pow(.92,1 + frame);
            assertEquals(90 * traveled,yaw,.00002);
            assertEquals(36 * traveled,pitch,.00002);
        }
    }

    @Test public void pointerMovesDuringRetryStayImmediateAndCancelClearsRetry() {
        NativeOrbitDamping m = new NativeOrbitDamping();
        assertFalse(m.prepareTick());
        m.drag(-180,0,false,1920,720);
        m.advance();
        assertTrue(m.prepareTick());
        m.advance();
        m.takeDistance(10,5,false);
        m.drag(-20,0,false,1920,720);
        m.advance();
        assertEquals((90*.92*.92 + 10)*.08,m.yaw,.00001);
        assertFalse(m.prepareTick());
        m.cancel();
        m.drag(-180,0,false,1920,720);
        m.advance();
        assertTrue(m.prepareTick());
    }
}
