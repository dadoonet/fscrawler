/*
 * Licensed to David Pilato (the "Author") under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. Author licenses this
 * file to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
 * Made from 🇫🇷🇪🇺 with ❤️ - 2011-2026
 */
package fr.pilato.elasticsearch.crawler.fs.test.integration.elasticsearch;

import com.carrotsearch.randomizedtesting.jupiter.RandomizedTest;
import com.jayway.jsonpath.JsonPath;
import fr.pilato.elasticsearch.crawler.fs.FsCrawlerImpl;
import fr.pilato.elasticsearch.crawler.fs.beans.CrawlerState;
import fr.pilato.elasticsearch.crawler.fs.beans.FsCrawlerCheckpointFileHandler;
import fr.pilato.elasticsearch.crawler.fs.client.ESSearchRequest;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettings;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettingsLoader;
import fr.pilato.elasticsearch.crawler.fs.test.framework.Slow;
import fr.pilato.elasticsearch.crawler.fs.test.integration.AbstractFsCrawlerITCase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

/** Test file selection and incremental crawls with include and exclude patterns. */
@Slow
class FsCrawlerTestIncludesIT extends AbstractFsCrawlerITCase {
    @Test
    void includes() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setIncludes(List.of("*/*_include\\.txt"));
        crawlAndAssert(fsSettings, List.of("/"), "/roottxtfile_include.txt");
    }

    @Test
    void subdirs_with_patterns() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setIncludes(List.of("*/*\\.txt"));
        crawlAndAssert(
                fsSettings,
                List.of(
                        "/",
                        "/subdir1",
                        "/subdir1/subdir11",
                        "/subdir1/subdir12",
                        "/subdir2",
                        "/subdir2/subdir21",
                        "/subdir2/subdir22"),
                "/roottxtfile.txt",
                "/subdir1/roottxtfile_multi_feed.txt",
                "/subdir1/subdir11/roottxtfile.txt",
                "/subdir1/subdir12/roottxtfile.txt",
                "/subdir2/roottxtfile_multi_feed.txt",
                "/subdir2/subdir21/roottxtfile.txt",
                "/subdir2/subdir22/roottxtfile.txt");
    }

    @Test
    void ignore_dir() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setExcludes(List.of("*/\\.ignore/", "/subdir/sub*"));
        crawlAndAssert(
                fsSettings,
                List.of("/", "/subdir", "/subdir/notsub"),
                "/subdir/notsub/roottxtfile.txt",
                "/subdir/roottxtfile.txt");
    }

    @Test
    void fscrawlerignore() throws Exception {
        crawlAndAssert(
                createTestSettings(),
                List.of("/", "/subdir1", "/subdir2", "/subdir2/subdir21", "/subdir2/subdir22"),
                "/roottxtfile.txt",
                "/subdir2/roottxtfile_multi_feed.txt",
                "/subdir2/subdir21/roottxtfile.txt",
                "/subdir2/subdir22/roottxtfile.txt");
    }

    @Test
    void excludes_override_matching_extensions() throws Exception {
        String pdf = file(".pdf");
        String doc = file("reports/", ".docx");
        file(".txt");
        file("confidential-", ".pdf");
        file("~", ".docx");
        scan(
                "includes: ['*\\.pdf', '*\\.docx']\n  excludes: ['*confidential*', '*/~*']",
                List.of("/", "/reports"),
                pdf,
                doc);
    }

    @Test
    void mixed_case_filters_apply_to_nested_files() throws Exception {
        String keep = file("Reports/", ".PDF");
        file("Reports/DRAFT-", ".Pdf");
        file("Reports/", ".doc");
        scan("includes: ['*\\.pdf']\n  excludes: ['*/draft-*']", List.of("/", "/Reports"), keep);
    }

    @Test
    void path_scoped_exclusion_keeps_same_name_elsewhere() throws Exception {
        String name = randomName() + ".txt";
        write("public/" + name);
        write("private/" + name);
        file("public/", ".csv");
        scan(
                "includes: ['*\\.txt']\n  excludes: ['/private/*\\.txt']",
                List.of("/", "/private", "/public"),
                "/public/" + name);
    }

    @Test
    void include_traverses_nonmatching_parents() throws Exception {
        String deep = file("one/two/three/", ".txt");
        file(".txt");
        file("one/two/three/", ".csv");
        scan("includes: ['/one/two/three/*\\.txt']", List.of("/", "/one", "/one/two", "/one/two/three"), deep);
    }

    @Test
    void excluded_directory_prunes_descendants_but_not_siblings() throws Exception {
        file("archive/", ".txt");
        file("archive/nested/", ".txt");
        String sibling = file("archive-old/nested/", ".txt");
        String nested = file("public/archive/", ".txt");
        scan(
                "includes: ['*\\.txt']\n  excludes: ['/archive/']",
                List.of("/", "/archive-old", "/archive-old/nested", "/public", "/public/archive"),
                sibling,
                nested);
    }

    @Test
    void adding_exclude_retains_existing_document_and_skips_new_match() throws Exception {
        String existing = file(".csv");
        scan("includes: ['*']", existing);
        file(".csv");
        String added = file(".txt");
        scan("excludes: ['*\\.csv']", existing, added);
    }

    @Test
    void removing_exclude_indexes_only_changed_matches() throws Exception {
        String initial = file(".txt");
        file(".csv");
        String changed = file(".csv");
        scan("excludes: ['*\\.csv']", initial);
        markChangedAfterScan(changed);
        scan("excludes: []", initial, changed);
    }

    @Test
    void narrowing_includes_retains_existing_document_and_skips_new_match() throws Exception {
        String existing = file(".txt");
        scan("includes: ['*\\.txt', '*\\.csv']", existing);
        file(".txt");
        String added = file(".csv");
        scan("includes: ['*\\.csv']", existing, added);
    }

    @Test
    void broadening_includes_indexes_only_changed_matches() throws Exception {
        String initial = file(".csv");
        file(".txt");
        String changed = file(".txt");
        scan("includes: ['*\\.csv']", initial);
        markChangedAfterScan(changed);
        scan("includes: ['*\\.csv', '*\\.txt']", initial, changed);
    }

    @Test
    void anchored_and_wildcard_directory_exclusions_retain_indexed_descendants_on_rescan() throws Exception {
        String anchored = file("archive/nested/", ".txt");
        String wildcard = file("backup/nested/", ".txt");
        List<String> folders = List.of("/", "/archive", "/archive/nested", "/backup", "/backup/nested");
        scan("includes: ['*\\.txt']", folders, anchored, wildcard);
        file("archive/nested/", ".txt");
        file("backup/nested/", ".txt");
        file("archive/" + randomName() + "/", ".txt");
        file("backup/" + randomName() + "/", ".txt");
        String added = file(".txt");
        scan("excludes: ['/archive/', '*/backup/']", folders, anchored, wildcard, added);
    }

    private Path files() {
        return rootTmpDir.resolve("files");
    }

    private String randomName() {
        return RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 8, 12);
    }

    private String file(String suffix) throws IOException {
        return file("", suffix);
    }

    private String file(String prefix, String suffix) throws IOException {
        String name = prefix + randomName() + suffix;
        write(name);
        return "/" + name;
    }

    private void write(String name) throws IOException {
        Path path = files().resolve(name);
        Files.createDirectories(path.getParent());
        Files.writeString(path, randomName());
    }

    private void scan(String filters, String... expected) throws Exception {
        scan(filters, List.of("/"), expected);
    }

    private void scan(String filters, List<String> folders, String... expected) throws Exception {
        Path yaml = rootTmpDir.resolve("_settings.yaml");
        Files.writeString(yaml, "fs:\n  index_content: false\n  " + filters + "\n");
        FsSettings settings = createTestSettings();
        settings.setFs(FsSettingsLoader.load(yaml).getFs());
        settings.getFs().setUrl(files().toString());
        crawlAndAssert(settings, folders, expected);
    }

    private void markChangedAfterScan(String virtualPath) throws IOException {
        // Move the checkpoint past the crawler's two-second overlap so the untouched file is unambiguously old.
        var handler = new FsCrawlerCheckpointFileHandler(metadataDir);
        var checkpoint = handler.read(getCrawlerName());
        Instant cutoff = Instant.now();
        checkpoint.setScanEndTime(cutoff);
        handler.write(getCrawlerName(), checkpoint);
        Path changed = files().resolve(virtualPath.substring(1));
        Files.setLastModifiedTime(changed, FileTime.from(cutoff.plusSeconds(1)));
    }

    private void crawlAndAssert(FsSettings settings, List<String> folders, String... expected) throws Exception {
        crawler = new FsCrawlerImpl(metadataDir, settings, 1, false);
        crawler.start();
        Awaitility.await()
                .atMost(Duration.ofSeconds(25))
                .until(() -> crawler.getFsParser().isClosed());
        crawler.close();
        crawler = null;
        var checkpoint = new FsCrawlerCheckpointFileHandler(metadataDir).read(settings.getName());
        Assertions.assertThat(checkpoint.getState()).isEqualTo(CrawlerState.COMPLETED);
        assertPaths(settings.getElasticsearch().getIndexFolder(), folders);
        assertPaths(settings.getElasticsearch().getIndex(), List.of(expected));
    }

    private void assertPaths(String index, List<String> expected) throws Exception {
        refresh(index);
        var response = client.search(new ESSearchRequest().withIndex(index).withSize(expected.size() + 1));
        Assertions.assertThat(response.getTotalHits())
                .as("Total hits in %s", index)
                .isEqualTo(expected.size());
        Assertions.assertThat(response.getHits())
                .as("Virtual paths in %s", index)
                .extracting(hit ->
                        JsonPath.<String>read(hit.getSource(), "$.path.virtual").replace('\\', '/'))
                .containsExactlyInAnyOrderElementsOf(expected);
    }
}
