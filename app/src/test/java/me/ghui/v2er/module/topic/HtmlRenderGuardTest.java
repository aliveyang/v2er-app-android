package me.ghui.v2er.module.topic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HtmlRenderGuardTest {

    @Test
    public void notifiesOnlyOncePerGeneration() {
        HtmlRenderGuard guard = new HtmlRenderGuard();
        int gen = guard.beginLoad();
        assertEquals(1, gen);
        assertFalse(guard.isCompleted(gen));

        assertTrue(guard.markCompleted(gen));
        assertTrue(guard.isCompleted(gen));
        assertFalse(guard.markCompleted(gen));
    }

    @Test
    public void staleGenerationCannotCompleteNewLoad() {
        HtmlRenderGuard guard = new HtmlRenderGuard();
        int first = guard.beginLoad();
        int second = guard.beginLoad();

        assertFalse(guard.markCompleted(first));
        assertFalse(guard.isCompleted(second));
        assertTrue(guard.markCompleted(second));
        assertTrue(guard.isCompleted(second));
    }

    @Test
    public void destroyedGuardBlocksFurtherLoadsAndCompletions() {
        HtmlRenderGuard guard = new HtmlRenderGuard();
        int gen = guard.beginLoad();
        guard.destroy();

        assertTrue(guard.isDestroyed());
        assertFalse(guard.markCompleted(gen));
        assertEquals(-1, guard.beginLoad());
    }
}
