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

import fr.pilato.elasticsearch.crawler.fs.beans.Doc;
import fr.pilato.elasticsearch.crawler.fs.beans.FileAbstractModel;
import fr.pilato.elasticsearch.crawler.fs.framework.FileAcl;
import fr.pilato.elasticsearch.crawler.fs.framework.FsCrawlerIllegalConfigurationException;
import fr.pilato.elasticsearch.crawler.fs.framework.FsCrawlerUtil;
import fr.pilato.elasticsearch.crawler.plugins.FsCrawlerExtensionFsProviderAbstract;
import fr.pilato.elasticsearch.crawler.plugins.FsCrawlerPlugin;
import fr.pilato.elasticsearch.crawler.plugins.FsCrawlerPluginException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.pf4j.Extension;

public class FsLocalPlugin extends FsCrawlerPlugin {
    private static final Logger logger = LogManager.getLogger();

    @Override
    protected String getName() {
        return "fs-local";
    }

    @Extension
    public static class FsCrawlerExtensionFsProviderLocal extends FsCrawlerExtensionFsProviderAbstract {

        private Path path;
        private String url;

        private static final Comparator<Path> PATH_COMPARATOR = Comparator.comparing(
                file -> FsCrawlerUtil.getModificationOrCreationTime(file.toFile()),
                Comparator.nullsLast(Comparator.naturalOrder()));

        @Override
        public String getType() {
            return "local";
        }

        @Override
        public boolean supportsCrawling() {
            return true;
        }

        // ========== FsCrawlerExtensionFsProvider methods (REST API) ==========

        @Override
        public InputStream readFile() throws FsCrawlerPluginException {
            try {
                return Files.newInputStream(path);
            } catch (IOException e) {
                throw new FsCrawlerPluginException("Can not open stream for path " + path, e);
            }
        }

        private String getFilename() {
            return path.getFileName().toString();
        }

        private long getFilesize() throws FsCrawlerPluginException {
            try {
                return Files.size(path);
            } catch (IOException e) {
                throw new FsCrawlerPluginException("Can not get filesize for " + path, e);
            }
        }

        @Override
        public Doc createDocument() throws FsCrawlerPluginException {
            logger.debug("Creating document from {}", getFilename());
            String filename = getFilename();

            Doc doc = new Doc();
            // The file name without the path
            doc.getFile().setFilename(filename);
            doc.getFile().setFilesize(getFilesize());
            // The virtual URL (not including the initial root dir)
            doc.getPath()
                    .setVirtual(FsCrawlerUtil.computeVirtualPathName(
                            fsSettings.getFs().getUrl(), filename));
            // The real URL on the filesystem
            doc.getPath().setReal(path.toAbsolutePath().toString());
            return doc;
        }

        @Override
        protected void parseSettings() {
            url = overlayString("url");
        }

        @Override
        protected void validateSettings() throws FsCrawlerIllegalConfigurationException {
            if (!hasOverlay()) {
                return;
            }
            if (FsCrawlerUtil.isNullOrEmpty(url)) {
                throw new FsCrawlerIllegalConfigurationException("local url is missing");
            }
            Path rootPath =
                    Path.of(fsSettings.getFs().getUrl()).toAbsolutePath().normalize();
            logger.debug("Reading file {} from {}", url, rootPath);

            path = rootPath.resolve(url).normalize();
            if (Files.notExists(path)) {
                throw new FsCrawlerIllegalConfigurationException("File " + path.toAbsolutePath() + " does not exist");
            }

            // Check that the url is under the rootPath
            if (!path.startsWith(rootPath)) {
                throw new FsCrawlerIllegalConfigurationException(
                        "File " + path.toAbsolutePath() + " is not within " + rootPath);
            }
        }

        // ========== Crawling methods ==========

        @Override
        public void openConnection() {
            // No connection needed for local filesystem
            logger.debug("Opening local filesystem connection");
        }

        @Override
        public void closeConnection() {
            // No connection to close for local filesystem
            logger.debug("Closing local filesystem connection");
        }

        @Override
        public boolean exists(String directory) {
            return new File(directory).exists();
        }

        @Override
        public Collection<FileAbstractModel> getFiles(String dir) {
            logger.debug("Listing local files from {}", dir);

            final Collection<FileAbstractModel> result = new ArrayList<>();
            try (Stream<Path> paths = Files.list(Paths.get(dir))) {
                paths.filter(p -> fsSettings.getFs().isFollowSymlinks() || !Files.isSymbolicLink(p))
                        .sorted(PATH_COMPARATOR.reversed())
                        .forEach(p -> result.add(toFileAbstractModel(dir, p.toFile())));
            } catch (IOException | UncheckedIOException | SecurityException e) {
                // An unreadable or incomplete listing must never look like an empty directory:
                // the crawler uses this result to reconcile deletions in Elasticsearch.
                throw new FsCrawlerPluginException("Can not list directory " + dir, e);
            }

            logger.debug("{} local files found", result.size());
            return result;
        }

        @Override
        public InputStream getInputStream(FileAbstractModel file) throws FsCrawlerPluginException {
            try {
                return new FileInputStream(file.getFullpath());
            } catch (FileNotFoundException e) {
                throw new FsCrawlerPluginException("Can not get input stream for " + file.getFullpath(), e);
            }
        }

        @Override
        public void closeInputStream(InputStream inputStream) throws FsCrawlerPluginException {
            try {
                inputStream.close();
            } catch (IOException e) {
                throw new FsCrawlerPluginException("Error while closing stream", e);
            }
        }

        /** Convert a File to a FileAbstractModel. */
        private FileAbstractModel toFileAbstractModel(String path, File file) {
            List<FileAcl> fileAcls =
                    fsSettings.getFs().isAclSupport() && fsSettings.getFs().isAttributesSupport()
                            ? FsCrawlerUtil.getFileAcls(file.toPath())
                            : Collections.emptyList();

            String separator = FsCrawlerUtil.getPathSeparator(fsSettings.getFs().getUrl());

            boolean isFile = file.isFile();
            return new FileAbstractModel(
                    file.getName(),
                    isFile,
                    FsCrawlerUtil.getModificationTime(file),
                    FsCrawlerUtil.getCreationTime(file),
                    FsCrawlerUtil.getLastAccessTime(file),
                    FsCrawlerUtil.getFileExtension(file),
                    resolveSeparator(path, separator),
                    resolveSeparator(file.getAbsolutePath(), separator),
                    file.length(),
                    FsCrawlerUtil.getOwnerName(file),
                    FsCrawlerUtil.getGroupName(file),
                    FsCrawlerUtil.getFilePermissions(file),
                    fileAcls,
                    FsCrawlerUtil.computeAclHash(fileAcls),
                    isFile && fsSettings.getFs().isUseCtime() ? readChangeTime(file.toPath()) : null);
        }

        private Instant readChangeTime(Path path) {
            try {
                return ((FileTime) Files.getAttribute(path, "unix:ctime")).toInstant();
            } catch (IOException | UnsupportedOperationException | IllegalArgumentException | SecurityException e) {
                logger.trace("Could not read inode change time for {}", path, e);
                return null;
            }
        }

        private String resolveSeparator(String path, String separator) {
            if (separator.equals("/")) {
                return path.replace("\\", "/");
            }
            return path.replace("/", "\\");
        }
    }
}
