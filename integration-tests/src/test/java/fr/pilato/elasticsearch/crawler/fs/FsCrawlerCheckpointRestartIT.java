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
package fr.pilato.elasticsearch.crawler.fs;

import static org.assertj.core.api.Assertions.assertThat;

import com.carrotsearch.randomizedtesting.jupiter.RandomizedTest;
import com.jayway.jsonpath.JsonPath;
import fr.pilato.elasticsearch.crawler.fs.beans.CrawlerState;
import fr.pilato.elasticsearch.crawler.fs.beans.Doc;
import fr.pilato.elasticsearch.crawler.fs.beans.FsCrawlerCheckpoint;
import fr.pilato.elasticsearch.crawler.fs.beans.FsCrawlerCheckpointFileHandler;
import fr.pilato.elasticsearch.crawler.fs.client.ESSearchRequest;
import fr.pilato.elasticsearch.crawler.fs.service.FsCrawlerDocumentServiceElasticsearchImpl;
import fr.pilato.elasticsearch.crawler.fs.service.FsCrawlerManagementServiceElasticsearchImpl;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettings;
import fr.pilato.elasticsearch.crawler.fs.test.framework.Slow;
import fr.pilato.elasticsearch.crawler.fs.test.integration.AbstractFsCrawlerITCase;
import fr.pilato.elasticsearch.crawler.plugins.fs.local.FsLocalPlugin.FsCrawlerExtensionFsProviderLocal;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

@Slow
class FsCrawlerCheckpointRestartIT extends AbstractFsCrawlerITCase {
    @Test
    void restartFromPeriodicCheckpoint() throws Exception {
        var settings = createTestSettings();
        var root = Files.createDirectory(rootTmpDir.resolve(randomName()));
        settings.getFs().setUrl(root.toString());
        settings.getFs().setIndexContent(false);
        Files.createDirectories(metadataDir.resolve(settings.getName()));
        // Cross the parser's 100-file save interval, then restore the last on-disk snapshot.
        int interval = 100;
        List<String> files = new ArrayList<>();
        for (int i = 0; i < interval + 2; i++) {
            String name = randomName() + ".txt";
            Files.writeString(root.resolve(name), randomName());
            files.add("/" + name);
        }
        var snapshot = stopDuringDirectory(settings, interval + 1, true);
        assertThat(snapshot.getState()).isEqualTo(CrawlerState.RUNNING);
        assertThat(snapshot.getFilesProcessed()).isEqualTo(interval);
        assertThat(snapshot.getPendingPaths()).isEmpty();
        assertThat(snapshot.getCurrentPath()).isEqualTo(root.toString());
        restartAndAssert(settings, snapshot, files, List.of("/"));
    }

    @Test
    void restartWithPendingSibling() throws Exception {
        verifyRestart(false);
    }

    @Test
    void interruptionDuringReplayPreservesProgress() throws Exception {
        verifyRestart(true);
    }

    private void verifyRestart(boolean interruptReplay) throws Exception {
        var settings = createTestSettings();
        var root = Files.createDirectory(rootTmpDir.resolve(randomName()));
        settings.getFs().setUrl(root.toString());
        settings.getFs().setIndexContent(false);
        Files.createDirectories(metadataDir.resolve(settings.getName()));
        int stopAfter = RandomizedTest.randomIntInRange(randomizedRandomForTests, 2, 5);
        List<String> files = new ArrayList<>();
        List<String> folders = new ArrayList<>(List.of("/"));
        for (int i = 0; i < 2; i++) {
            String folder = randomName();
            var directory = Files.createDirectory(root.resolve(folder));
            folders.add("/" + folder);
            for (int j = 0; j <= stopAfter; j++) {
                String name = randomName() + ".txt";
                Files.writeString(directory.resolve(name), randomName());
                files.add("/" + folder + "/" + name);
            }
        }

        var stopped = stopDuringDirectory(settings, stopAfter, false);
        assertThat(stopped.getCompletedPaths()).contains(root.toString());
        assertThat(stopped.getPendingPaths()).hasSize(2).startsWith(stopped.getCurrentPath());
        assertThat(stopped.getFilesProcessed()).isEqualTo(stopAfter);
        assertThat(stopped.getCurrentPathFilesIndexedCount()).isEqualTo(stopAfter);
        if (interruptReplay) {
            var replay = stopDuringDirectory(settings, stopAfter - 1, false);
            assertThat(replay.getScanId()).isEqualTo(stopped.getScanId());
            assertThat(replay.getCurrentPath()).isEqualTo(stopped.getCurrentPath());
            assertThat(replay.getFilesProcessed()).isEqualTo(stopAfter);
            assertThat(replay.getCurrentPathFilesIndexedCount()).isEqualTo(stopAfter);
        } else {
            // A checkpoint from the previous implementation has the interrupted directory last.
            stopped.addPath(stopped.pollNextPath());
            new FsCrawlerCheckpointFileHandler(metadataDir).write(settings.getName(), stopped);
        }

        restartAndAssert(settings, stopped, files, folders);
    }

    private void restartAndAssert(
            FsSettings settings, FsCrawlerCheckpoint stopped, List<String> files, List<String> folders)
            throws Exception {
        crawler = new FsCrawlerImpl(metadataDir, settings, 1, false);
        crawler.start();
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .until(() -> crawler.getFsParser().isClosed());
        crawler.close();
        crawler = null;
        var completed = new FsCrawlerCheckpointFileHandler(metadataDir).read(settings.getName());
        assertThat(completed.getScanId()).isEqualTo(stopped.getScanId());
        assertThat(completed.getState()).isEqualTo(CrawlerState.COMPLETED);
        assertThat(completed.getScanEndTime()).isNotNull();
        assertThat(completed.getPendingPaths()).isEmpty();
        assertThat(completed.getCompletedPaths()).isEmpty();
        assertThat(completed.getCurrentPath()).isNull();
        assertThat(completed.getCurrentPathFilesIndexedCount()).isZero();
        assertPaths(settings.getElasticsearch().getIndex(), files);
        assertPaths(settings.getElasticsearch().getIndexFolder(), folders);
        assertThat(completed.getFilesProcessed()).isEqualTo(files.size());
    }

    // Stop synchronously after a real write is queued, independent of filesystem order or cluster speed.
    private FsCrawlerCheckpoint stopDuringDirectory(FsSettings settings, int limit, boolean restoreSnapshot)
            throws Exception {
        var provider = new FsCrawlerExtensionFsProviderLocal();
        provider.start(settings);
        try (var management = new FsCrawlerManagementServiceElasticsearchImpl(settings);
                var documents = new FsCrawlerDocumentServiceElasticsearchImpl(settings) {
                    FsParser parser;
                    FsCrawlerCheckpoint snapshot;
                    int writes;

                    @Override
                    public void index(String index, String id, Doc doc, String pipeline) {
                        super.index(index, id, doc, pipeline);
                        if (++writes == limit) {
                            if (restoreSnapshot) {
                                try {
                                    snapshot = parser.getCheckpointHandler().read(settings.getName());
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            }
                            parser.close();
                        }
                    }
                }) {
            management.start();
            documents.start();
            documents.createSchema();
            var parser = new FsParser(settings, metadataDir, management, documents, 1, false, provider);
            documents.parser = parser;
            parser.closed.set(false);
            parser.run();
            if (restoreSnapshot) {
                assertThat(documents.snapshot).isNotNull();
                parser.getCheckpointHandler().write(settings.getName(), documents.snapshot);
                return documents.snapshot;
            }
        }
        var checkpoint = new FsCrawlerCheckpointFileHandler(metadataDir).read(settings.getName());
        assertThat(checkpoint.getState()).isEqualTo(CrawlerState.STOPPED);
        assertThat(checkpoint.getScanEndTime()).isNull();
        return checkpoint;
    }

    private void assertPaths(String index, List<String> expected) throws Exception {
        refresh(index);
        var response = client.search(new ESSearchRequest().withIndex(index).withSize(expected.size() + 1));
        assertThat(response.getTotalHits()).isEqualTo(expected.size());
        assertThat(response.getHits())
                .extracting(hit ->
                        JsonPath.<String>read(hit.getSource(), "$.path.virtual").replace('\\', '/'))
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    private String randomName() {
        return RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 8, 12);
    }
}
