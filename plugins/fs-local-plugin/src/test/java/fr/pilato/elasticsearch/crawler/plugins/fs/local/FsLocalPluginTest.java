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
 * Made from 🇫🇷🇪🇺 with ❤️ - 2011-2027
 */
package fr.pilato.elasticsearch.crawler.plugins.fs.local;

import com.carrotsearch.randomizedtesting.jupiter.RandomizedTest;
import fr.pilato.elasticsearch.crawler.fs.beans.FileAbstractModel;
import fr.pilato.elasticsearch.crawler.fs.framework.FsCrawlerIllegalConfigurationException;
import fr.pilato.elasticsearch.crawler.fs.framework.FsCrawlerUtil;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettings;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettingsLoader;
import fr.pilato.elasticsearch.crawler.fs.test.framework.AbstractFSCrawlerTestCase;
import fr.pilato.elasticsearch.crawler.plugins.FsCrawlerExtensionFsProvider;
import fr.pilato.elasticsearch.crawler.plugins.FsCrawlerPluginException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class FsLocalPluginTest extends AbstractFSCrawlerTestCase {

    private FsCrawlerExtensionFsProvider localPlugin;

    @BeforeEach
    void setUp() {
        FsSettings fsSettings = FsSettingsLoader.load();
        FsLocalPlugin.FsCrawlerExtensionFsProviderLocal plugin = new FsLocalPlugin.FsCrawlerExtensionFsProviderLocal();
        plugin.start(fsSettings);
        localPlugin = plugin;
    }

    @Test
    void getFiles() throws Exception {
        Path tempDir = Files.createTempDirectory("testGetFiles");
        // File1 is created first
        Path tempFile1 = Files.createFile(tempDir.resolve("file1.txt"));

        // Wait for 100ms to make sure file2 is created after
        FsCrawlerUtil.waitFor(Duration.ofMillis(100));

        // Then file2
        Path tempFile2 = Files.createFile(tempDir.resolve("file2.txt"));

        Collection<FileAbstractModel> files = localPlugin.getFiles(tempDir.toString());

        Assertions.assertThat(files).hasSize(2);
        Iterator<FileAbstractModel> iterator = files.iterator();
        // Files should be sorted by modification time (most recent first)
        Assertions.assertThat(iterator.next().getName())
                .isEqualTo(tempFile2.toFile().getName());
        Assertions.assertThat(iterator.next().getName())
                .isEqualTo(tempFile1.toFile().getName());

        // Clean up
        Files.delete(tempFile1);
        Files.delete(tempFile2);
        Files.delete(tempDir);
    }

    @Test
    void readsInodeChangeTimeOnlyWhenEnabled() throws Exception {
        Path dir = Files.createDirectory(testTmpDir.resolve(randomValue()));
        Assumptions.assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("unix"));
        Path file = Files.createFile(dir.resolve(randomValue()));
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(1))));
        Instant mtime = Files.getLastModifiedTime(file).toInstant();
        Instant ctime = ((FileTime) Files.getAttribute(file, "unix:ctime")).toInstant();
        Assertions.assertThat(ctime).isAfter(mtime);

        FileAbstractModel byDefault =
                localPlugin.getFiles(dir.toString()).iterator().next();
        Assertions.assertThat(byDefault.getChangeTime()).isNull();
        Assertions.assertThat(byDefault.getLastModifiedDate()).isEqualTo(mtime);

        Path config = Files.writeString(testTmpDir.resolve(randomValue() + ".yaml"), "fs:\n  use_ctime: true\n");
        localPlugin.start(FsSettingsLoader.load(config));
        FileAbstractModel enabled =
                localPlugin.getFiles(dir.toString()).iterator().next();
        Assertions.assertThat(enabled.getChangeTime()).isEqualTo(ctime);
        Assertions.assertThat(enabled.getLastModifiedDate()).isEqualTo(mtime);
    }

    @Test
    void exists() throws Exception {
        Path tempDir = Files.createTempDirectory("testExists");
        Assertions.assertThat(localPlugin.exists(tempDir.toString())).isTrue();
        Assertions.assertThat(localPlugin.exists(tempDir.resolve("nonexistent").toString()))
                .isFalse();

        // Clean up
        Files.delete(tempDir);
    }

    @Test
    void getType() {
        Assertions.assertThat(localPlugin.getType()).isEqualTo("local");
    }

    @Test
    void overlayWithoutUrlFails() {
        FsSettings fsSettings = FsSettingsLoader.load();
        FsLocalPlugin.FsCrawlerExtensionFsProviderLocal plugin = new FsLocalPlugin.FsCrawlerExtensionFsProviderLocal();
        String extraField = RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 12)
                .toLowerCase(Locale.ROOT);
        String extraValue = RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 12)
                .toLowerCase(Locale.ROOT);

        Assertions.assertThatThrownBy(() -> plugin.start(fsSettings, Map.of(extraField, extraValue)))
                .isInstanceOf(FsCrawlerIllegalConfigurationException.class)
                .hasMessageContaining("local url is missing");
    }

    @Test
    void missingDirectoryIsNotAnEmptyListing() {
        Path missing = testTmpDir.resolve(randomValue());
        Assertions.assertThatThrownBy(() -> localPlugin.getFiles(missing.toString()))
                .isInstanceOf(FsCrawlerPluginException.class)
                .hasCauseInstanceOf(IOException.class)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void successfullyListedEmptyDirectoryIsEmpty() throws Exception {
        Path empty = Files.createDirectory(testTmpDir.resolve(randomValue()));
        Assertions.assertThat(localPlugin.getFiles(empty.toString())).isEmpty();
    }

    @Test
    void accessDeniedIsNotAnEmptyListing() {
        Path directory = testTmpDir.resolve(randomValue());
        AccessDeniedException failure = new AccessDeniedException(directory.toString());
        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class)) {
            files.when(() -> Files.list(directory)).thenThrow(failure);
            Assertions.assertThatThrownBy(() -> localPlugin.getFiles(directory.toString()))
                    .isInstanceOf(FsCrawlerPluginException.class)
                    .hasCause(failure);
        }
    }

    @Test
    void interruptedEnumerationFailsAndClosesStream() {
        Path directory = testTmpDir.resolve(randomValue());
        Path child = directory.resolve(randomValue());
        IOException failure = new IOException("The specified network name is no longer available");
        AtomicBoolean closed = new AtomicBoolean();
        Stream<Path> entries = Stream.concat(Stream.of(child), Stream.<Path>generate(() -> {
                    throw new UncheckedIOException(failure);
                }))
                .onClose(() -> closed.set(true));
        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class)) {
            files.when(() -> Files.list(directory)).thenReturn(entries);
            Assertions.assertThatThrownBy(() -> localPlugin.getFiles(directory.toString()))
                    .isInstanceOf(FsCrawlerPluginException.class)
                    .hasRootCause(failure);
            Assertions.assertThat(closed).isTrue();
        }
    }

    private String randomValue() {
        return RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 16)
                .toLowerCase(Locale.ROOT);
    }
}
