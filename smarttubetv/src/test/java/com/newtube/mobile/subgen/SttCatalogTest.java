package com.newtube.mobile.subgen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SttCatalogTest {
    @Test
    public void everyFileIsPinned() {
        for (SttCatalog.Model model : SttCatalog.MODELS) {
            Set<String> names = new HashSet<>();
            for (SttCatalog.FileSpec file : model.files) {
                assertPinned(file);
                assertTrue("duplicate " + file.name, names.add(file.name));
                // A Hugging Face address names a commit, never a branch.
                assertTrue(file.url, file.url.matches("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+"));
            }
        }
        assertPinned(SttCatalog.VAD);
        for (String abi : new String[]{"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}) {
            List<SttCatalog.FileSpec> files = SttCatalog.engineFiles(abi);
            assertFalse(abi, files.isEmpty());
            for (SttCatalog.FileSpec file : files) {
                assertPinned(file);
                assertTrue(file.rangeStart > 0 && file.rangeLength > 0 && file.rangeLength < file.size);
                assertTrue(file.url.contains("/releases/download/v" + SttCatalog.ENGINE_VERSION + "/"));
            }
        }
        assertTrue(SttCatalog.engineFiles("mips").isEmpty());
        assertTrue(SttCatalog.engineFiles(null).isEmpty());
    }

    private static void assertPinned(SttCatalog.FileSpec file) {
        assertTrue(file.name, file.sha256.matches("[0-9a-f]{64}"));
        assertTrue(file.size > 0);
        assertTrue(file.url.startsWith("https://"));
        assertTrue(SttCatalog.isAllowedHost(okhttp3.HttpUrl.parse(file.url).host()));
    }

    @Test
    public void languagesAndLookups() {
        assertSame(SttCatalog.HEBREW, SttCatalog.forLanguage("iw"));
        assertSame(SttCatalog.HEBREW, SttCatalog.forLanguage("he-IL"));
        assertSame(SttCatalog.ENGLISH, SttCatalog.forLanguage("en_US"));
        assertNull(SttCatalog.forLanguage("fr"));
        assertNull(SttCatalog.forLanguage(""));
        assertSame(SttCatalog.ENGLISH, SttCatalog.byId("whisper-base-en"));
        assertEquals(2, SttCatalog.languages().size());
    }

    @Test
    public void onlyKnownHostsAreAllowed() {
        assertTrue(SttCatalog.isAllowedHost("huggingface.co"));
        assertTrue(SttCatalog.isAllowedHost("us.aws.cdn.hf.co"));
        assertTrue(SttCatalog.isAllowedHost("release-assets.githubusercontent.com"));
        assertFalse(SttCatalog.isAllowedHost("evilhf.co"));
        assertFalse(SttCatalog.isAllowedHost("huggingface.co.evil.com"));
        assertFalse(SttCatalog.isAllowedHost("raw.githubusercontent.com"));
        assertFalse(SttCatalog.isAllowedHost(null));
    }
}
