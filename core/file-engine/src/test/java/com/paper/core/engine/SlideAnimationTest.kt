package com.paper.core.engine

import com.paper.core.engine.slides.AnimTarget
import com.paper.core.engine.slides.Formula
import com.paper.core.engine.slides.Placement
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.slides.SlideTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PowerPoint animations and transitions are read and played back as PowerPoint plays them. */
class SlideAnimationTest {

    private fun reopened(): Pair<PptxDoc, AnimatedDeck.Ids> {
        val (doc, ids) = AnimatedDeck.build()
        // Saved and opened again, as a file from PowerPoint would be.
        val file = java.io.File.createTempFile("anim", ".pptx").also { it.deleteOnExit() }
        file.outputStream().use { doc.write(it) }
        return PptxDoc.load(file, com.paper.core.common.DocFormat.PPTX) to ids
    }

    private val centre = Placement(0.5f, 0.3f, 0.8f, 0.2f)

    @Test fun transitionsAreRead() {
        val (doc, _) = reopened()
        val t0 = doc.timeline(0).transition!!
        assertEquals("fade", t0.kind); assertEquals(750L, t0.durationMs)
        val t1 = doc.timeline(1).transition!!
        assertEquals("push", t1.kind); assertEquals("u", t1.option); assertEquals(1000L, t1.durationMs)
        // PowerPoint 2010 transition in mc:AlternateContent: the newer choice wins, with its own length.
        val t2 = doc.timeline(2).transition!!
        assertEquals("vortex", t2.kind); assertEquals(1200L, t2.durationMs); assertEquals(3000L, t2.advanceAfterMs)
    }

    @Test fun clicksBecomeSteps() {
        val (doc, ids) = reopened()
        val tl = doc.timeline(1)
        assertEquals(4, tl.steps)
        assertTrue(AnimTarget(ids.bullets, 0) in tl.targets)
        assertTrue(AnimTarget(ids.bullets, 2) in tl.targets)
        // The three bullets follow one another: the second click lasts until the third has wiped in.
        assertEquals(1500L, tl.stepLengthMs(2))
        assertEquals(2000L, tl.stepLengthMs(3))
        assertTrue(doc.timeline(0).isEmpty)
        // An effect that starts after the previous one at the very start plays as the slide arrives.
        assertEquals(0, doc.timeline(2).steps)
        assertEquals(700L, doc.timeline(2).stepLengthMs(0))
    }

    @Test fun flyInComesFromBelowAndLands() {
        val (doc, ids) = reopened()
        val tl = doc.timeline(1)
        val t = AnimTarget(ids.title)
        assertFalse("hidden before its click", tl.look(t, 0, 0, centre).visible)
        val start = tl.look(t, 1, 0, centre)
        assertTrue(start.visible)
        // Starts off the bottom edge: y = 1 + h/2 instead of 0.3.
        assertEquals(1f + 0.1f - 0.3f, start.dy, 1e-3f)
        val mid = tl.look(t, 1, 250, centre)
        assertTrue(mid.dy > 0f && mid.dy < start.dy)
        val end = tl.look(t, 1, 500, centre)
        assertEquals(0f, end.dy, 1e-3f)
        assertTrue(tl.look(t, 4, 0, centre).untouched)
    }

    @Test fun fadeWipeSpinPathAndExit() {
        val (doc, ids) = reopened()
        val tl = doc.timeline(1)
        val circle = AnimTarget(ids.circle)
        assertEquals(0.5f, tl.look(circle, 1, 250, centre).alpha, 0.05f)
        // Bullets: the second is hidden until the first has wiped in, then reveals from the left.
        assertFalse(tl.look(AnimTarget(ids.bullets, 1), 2, 100, centre).visible)
        val wiping = tl.look(AnimTarget(ids.bullets, 1), 2, 750, centre)
        assertTrue(wiping.visible)
        assertNotNull(wiping.reveal); assertEquals("wipe(left)", wiping.reveal!!.filter); assertEquals(0.5f, wiping.reveal!!.shown, 0.05f)
        assertNull(tl.look(AnimTarget(ids.bullets, 0), 2, 1500, centre).reveal)
        assertEquals(180f, tl.look(circle, 3, 1000, centre).rotation, 1f)
        assertEquals(0.2f, tl.look(AnimTarget(ids.square), 4, 500, centre).dx, 0.01f)
        assertEquals(0.4f, tl.look(AnimTarget(ids.square), 4, 1000, centre).dx, 0.01f)
        assertFalse("gone after its exit", tl.look(circle, 4, 600, centre).visible)
    }

    @Test fun zoomInScales() {
        val (doc, ids) = reopened()
        val tl = doc.timeline(2)
        val l = tl.look(AnimTarget(ids.box), 0, 350, centre)
        assertTrue(l.visible); assertTrue(l.sx > 0.1f && l.sx < 1f); assertTrue(l.alpha < 1f)
        assertEquals(1f, tl.look(AnimTarget(ids.box), 0, 700, centre).sx, 1e-3f)
    }

    @Test fun formulasAndPaths() {
        val vars = mapOf("ppt_x" to 0.25f, "ppt_y" to 0.5f, "ppt_w" to 0.2f, "ppt_h" to 0.1f, "$" to 0.5f)
        assertEquals(1.05f, Formula.parse("1+#ppt_h/2").eval(vars), 1e-4f)
        assertEquals(-0.1f, Formula.parse("0-#ppt_w/2").eval(vars), 1e-4f)
        assertEquals(1f, Formula.parse("sin(pi*$)").eval(vars), 1e-4f)
        assertEquals(0.5f, Formula.parse("#ppt_x+#ppt_x").eval(vars), 1e-4f)
        val pts = SlideTimeline.pathPoints("M 0 0 L 0.5 0 L 0.5 0.5 E")
        assertEquals(49, pts.size)
        assertEquals(0.5f, pts[24].first, 0.02f); assertEquals(0f, pts[24].second, 0.02f)
        assertEquals(0.5f, pts.last().second, 1e-3f)
    }
}
