package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LightweightViewModelTest {

    @Test
    public void webPageViewModelKeepsSmallState() {
        WebPageViewModel viewModel = new WebPageViewModel(new SavedStateHandle());
        viewModel.setStartUrl("https://v2ex.com");
        viewModel.setCurrentUrl("https://v2ex.com/t/1");
        viewModel.setForceWebView(true);
        viewModel.setScrollY(120);

        assertEquals("https://v2ex.com", viewModel.getStartUrl());
        assertEquals("https://v2ex.com/t/1", viewModel.getCurrentUrl());
        assertTrue(viewModel.isForceWebView());
        assertEquals(120, viewModel.getScrollY());
    }

    @Test
    public void manualAndGalleryStateRestore() {
        UserManualViewModel manual = new UserManualViewModel(new SavedStateHandle());
        assertEquals(-1, manual.getScrollY());
        manual.setScrollY(66);
        assertEquals(66, manual.getScrollY());

        GalleryViewModel gallery = new GalleryViewModel(new SavedStateHandle());
        assertEquals(3, gallery.getPosition(3));
        gallery.setPosition(7);
        assertEquals(7, gallery.getPosition(3));

        PageHostViewModel host = new PageHostViewModel(new SavedStateHandle());
        host.setPageId("SETTING");
        assertEquals("SETTING", host.getPageId());
        assertFalse(host.getPageId().isEmpty());
    }
}
