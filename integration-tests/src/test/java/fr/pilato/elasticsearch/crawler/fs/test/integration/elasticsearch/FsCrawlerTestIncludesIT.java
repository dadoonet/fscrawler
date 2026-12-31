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
import fr.pilato.elasticsearch.crawler.fs.framework.FsCrawlerUtil;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettings;
import fr.pilato.elasticsearch.crawler.fs.test.framework.Slow;
import fr.pilato.elasticsearch.crawler.fs.test.integration.AbstractFsCrawlerITCase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

/** Test includes crawler settings */
class FsCrawlerTestIncludesIT extends AbstractFsCrawlerITCase {
    @Test
    void includes() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setIncludes(List.of("*/*_include\\.txt"));
        crawler = startCrawler(fsSettings);
        countTestHelper(new ESSearchRequest().withIndex(getCrawlerName() + FsCrawlerUtil.INDEX_SUFFIX_DOCS), 1L, null);
    }

    @Test
    void subdirs_with_patterns() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setIncludes(List.of("*/*\\.txt"));
        crawler = startCrawler(fsSettings);

        // We expect to have seven files
        countTestHelper(new ESSearchRequest().withIndex(getCrawlerName() + FsCrawlerUtil.INDEX_SUFFIX_DOCS), 7L, null);
    }

    @Test
    void ignore_dir() throws Exception {
        FsSettings fsSettings = createTestSettings();
        fsSettings.getFs().setExcludes(List.of("*/\\.ignore/", "/subdir/sub*"));
        crawler = startCrawler(fsSettings);

        // We expect to have two files: subdir/notsub/roottxtfile.txt and subdir/roottxtfile.txt
        countTestHelper(new ESSearchRequest().withIndex(getCrawlerName() + FsCrawlerUtil.INDEX_SUFFIX_DOCS), 2L, null);
    }

    @Test
    void fscrawlerignore() throws Exception {
        crawler = startCrawler();

        // We expect to have 4 files as subdir1 should be ignored
        countTestHelper(new ESSearchRequest().withIndex(getCrawlerName() + FsCrawlerUtil.INDEX_SUFFIX_DOCS), 4L, null);
    }

    @Test
    @Slow
    void directory_exclusions_retain_indexed_descendants_on_rescan() throws Exception {
        Path root = Files.createDirectory(rootTmpDir.resolve("files"));
        String name = RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 12) + ".txt";
        Path archive = Files.createDirectories(root.resolve("archive/nested"));
        Path backup = Files.createDirectories(root.resolve("backup/nested"));
        Files.createFile(archive.resolve(name));
        Files.createFile(backup.resolve(name));

        FsSettings settings = createTestSettings();
        settings.getFs().setUrl(root.toString());
        settings.getFs().setIndexContent(false);
        String archived = "/archive/nested/" + name;
        String backedUp = "/backup/nested/" + name;
        crawlOnceAndAssertPaths(settings, archived, backedUp);

        settings.getFs().setExcludes(List.of("/archive/", "*/backup/"));
        Files.createFile(archive.resolve("new-" + name));
        Files.createFile(backup.resolve("new-" + name));
        Files.createFile(root.resolve(name));
        crawlOnceAndAssertPaths(settings, archived, backedUp, "/" + name);
    }

    private void crawlOnceAndAssertPaths(FsSettings settings, String... expected) throws Exception {
        // Wait for cleanup to finish before checking that previously indexed documents survived.
        try (FsCrawlerImpl job = new FsCrawlerImpl(metadataDir, settings, 1, false)) {
            job.start();
            Awaitility.await()
                    .atMost(Duration.ofSeconds(25))
                    .until(() -> job.getFsParser().isClosed());
        }
        var checkpoint = new FsCrawlerCheckpointFileHandler(metadataDir).read(settings.getName());
        Assertions.assertThat(checkpoint.getState()).isEqualTo(CrawlerState.COMPLETED);
        String index = settings.getElasticsearch().getIndex();
        refresh(index);
        refresh(settings.getElasticsearch().getIndexFolder());
        var response = client.search(new ESSearchRequest().withIndex(index).withSize(expected.length + 1));
        Assertions.assertThat(response.getHits())
                .extracting(hit ->
                        JsonPath.<String>read(hit.getSource(), "$.path.virtual").replace('\\', '/'))
                .containsExactlyInAnyOrder(expected);
    }
}
