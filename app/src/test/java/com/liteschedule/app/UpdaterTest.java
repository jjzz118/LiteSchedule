package com.liteschedule.app;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UpdaterTest {

    @Test
    public void resolveEndpoint_supportsOwnerRepoGitHubUrlAndCustomJson() {
        Updater.Endpoint fromShort = Updater.resolveEndpoint("jjzz118/LiteSchedule");
        assertNotNull(fromShort);
        assertEquals("https://api.github.com/repos/jjzz118/LiteSchedule/releases/latest", fromShort.url);
        assertEquals(Updater.SourceType.GITHUB_RELEASES, fromShort.type);
        assertEquals("jjzz118/LiteSchedule", fromShort.githubRepo);

        Updater.Endpoint fromGhUrl = Updater.resolveEndpoint("https://github.com/jjzz118/LiteSchedule/releases");
        assertNotNull(fromGhUrl);
        assertEquals("https://api.github.com/repos/jjzz118/LiteSchedule/releases/latest", fromGhUrl.url);
        assertEquals(Updater.SourceType.GITHUB_RELEASES, fromGhUrl.type);
        assertEquals("jjzz118/LiteSchedule", fromGhUrl.githubRepo);

        Updater.Endpoint fromCustom = Updater.resolveEndpoint("https://cdn.example.com/liteschedule/version.json");
        assertNotNull(fromCustom);
        assertEquals("https://cdn.example.com/liteschedule/version.json", fromCustom.url);
        assertEquals(Updater.SourceType.CUSTOM_JSON, fromCustom.type);
        assertNull(fromCustom.githubRepo);

        assertNull(Updater.resolveEndpoint("not a valid source"));
    }

    @Test
    public void buildCheckCandidates_prioritizesChinaMirrorsThenDirectThenApi() {
        Updater.Endpoint ep = Updater.resolveEndpoint("jjzz118/LiteSchedule");
        assertNotNull(ep);
        List<Updater.Candidate> candidates = Updater.buildCheckCandidates(ep, "");

        assertEquals(5, candidates.size());
        assertEquals(
                "https://gh-proxy.com/https://github.com/jjzz118/LiteSchedule/releases/latest/download/version.json",
                candidates.get(0).url
        );
        assertEquals(Updater.SourceType.CUSTOM_JSON, candidates.get(0).type);
        assertTrue(candidates.get(1).url.startsWith("https://hk.gh-proxy.com/"));
        assertTrue(candidates.get(2).url.startsWith("https://ghfast.top/"));
        assertEquals(
                "https://github.com/jjzz118/LiteSchedule/releases/latest/download/version.json",
                candidates.get(3).url
        );
        assertEquals(
                "https://api.github.com/repos/jjzz118/LiteSchedule/releases/latest",
                candidates.get(4).url
        );
        assertEquals(Updater.SourceType.GITHUB_RELEASES, candidates.get(4).type);
    }

    @Test
    public void buildDownloadCandidates_includesChinaProxiesAndDirect() {
        String raw = "https://github.com/jjzz118/LiteSchedule/releases/download/v1.0.0/LiteSchedule-v1.0.0-release.apk";
        List<String> candidates = Updater.buildDownloadCandidates("https://gh-proxy.com/" + raw, "");

        assertEquals(4, candidates.size());
        assertEquals("https://gh-proxy.com/" + raw, candidates.get(0));
        assertEquals("https://hk.gh-proxy.com/" + raw, candidates.get(1));
        assertEquals("https://ghfast.top/" + raw, candidates.get(2));
        assertEquals(raw, candidates.get(3));
    }

    @Test
    public void parseCustomManifestJson_supportsStandardAndLegacyFields() throws Exception {
        String json = "{"
                + "\"versionCode\": 2,"
                + "\"versionName\": \"1.1.0\","
                + "\"apkUrl\": \"https://github.com/jjzz118/LiteSchedule/releases/download/v1.1.0/LiteSchedule-v1.1.0-release.apk\","
                + "\"changelog\": \"支持 GitHub Releases 国内免代理更新\","
                + "\"sha256\": \"abcdef0123456789\""
                + "}";
        Updater.Info info = Updater.parseCustomManifestJson(json);
        assertEquals(2, info.code);
        assertEquals("1.1.0", info.name);
        assertEquals("https://github.com/jjzz118/LiteSchedule/releases/download/v1.1.0/LiteSchedule-v1.1.0-release.apk", info.url);
        assertEquals("支持 GitHub Releases 国内免代理更新", info.note);
        assertEquals("abcdef0123456789", info.sha);
    }

    @Test
    public void parseGitHubReleaseJson_picksReleaseApkAsset() throws Exception {
        String json = "{"
                + "\"tag_name\": \"v1.1.0\","
                + "\"body\": \"优化更新线路\","
                + "\"assets\": ["
                + "  {\"name\": \"version.json\", \"browser_download_url\": \"https://github.com/jjzz118/LiteSchedule/releases/download/v1.1.0/version.json\"},"
                + "  {\"name\": \"LiteSchedule-v1.1.0-release.apk\", \"browser_download_url\": \"https://github.com/jjzz118/LiteSchedule/releases/download/v1.1.0/LiteSchedule-v1.1.0-release.apk\"}"
                + "]"
                + "}";
        Updater.Info info = Updater.parseGitHubReleaseJson(json);
        assertEquals(0, info.code);
        assertEquals("1.1.0", info.name);
        assertEquals("https://github.com/jjzz118/LiteSchedule/releases/download/v1.1.0/LiteSchedule-v1.1.0-release.apk", info.url);
        assertEquals("优化更新线路", info.note);
    }

    @Test
    public void isNewerVersion_comparesVersionCodeAndSemVer() {
        assertTrue(Updater.isNewerVersion("1.1.0", 2, "1.0.0", 1));
        assertFalse(Updater.isNewerVersion("1.1.0", 1, "1.0.0", 1));
        assertTrue(Updater.isNewerVersion("v1.2.0", 0, "1.1.0", 2));
        assertFalse(Updater.isNewerVersion("v1.0.0", 0, "1.0.0", 1));
    }

    @Test
    public void isValidApkZip_validatesZipMagicAndMinSize() throws Exception {
        File tmp = File.createTempFile("liteschedule-test", ".apk");
        try {
            byte[] valid = new byte[2048];
            valid[0] = 0x50;
            valid[1] = 0x4B;
            valid[2] = 0x03;
            valid[3] = 0x04;
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(valid);
            }
            assertTrue(Updater.isValidApkZip(tmp));

            byte[] invalid = "<html>404</html>".getBytes("UTF-8");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(invalid);
            }
            assertFalse(Updater.isValidApkZip(tmp));
        } finally {
            tmp.delete();
        }
    }
}
