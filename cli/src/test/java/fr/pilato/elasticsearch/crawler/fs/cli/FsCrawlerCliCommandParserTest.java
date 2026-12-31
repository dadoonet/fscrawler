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
package fr.pilato.elasticsearch.crawler.fs.cli;

import fr.pilato.elasticsearch.crawler.fs.test.framework.AbstractFSCrawlerTestCase;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import picocli.CommandLine;

/** We want to test FSCrawler main app */
class FsCrawlerCliCommandParserTest extends AbstractFSCrawlerTestCase {

    private Path metadataDir;

    @BeforeEach
    void createFsCrawlerJobDir() {
        metadataDir = rootTmpDir.resolve(".fscrawler");
    }

    @Test
    void commandParserWithNoArguments() {
        FsCrawlerCli.FsCrawlerCommand command = FsCrawlerCli.commandParser(new String[0]);
        Assertions.assertThat(command).isNotNull();
        Assertions.assertThat(command.jobName).isNullOrEmpty();
        Assertions.assertThat(command.configDir).isNull();
        Assertions.assertThat(command.loop).isEqualTo(-1);
        Assertions.assertThat(command.rest).isFalse();
        Assertions.assertThat(command.silent).isFalse();
    }

    @Test
    void commandParserWithJobBeforeOptions() {
        String configDir = metadataDir.resolve("path with spaces").toString();
        String[] args = {jobName, "--loop", "-1", "--config_dir", configDir, "--rest"};
        FsCrawlerCli.FsCrawlerCommand command = FsCrawlerCli.commandParser(args);
        Assertions.assertThat(command.jobName).containsExactly(jobName);
        Assertions.assertThat(command.loop).isEqualTo(-1);
        Assertions.assertThat(command.configDir).isEqualTo(configDir);
        Assertions.assertThat(command.rest).isTrue();
    }

    @Test
    void commandParserRejectsUnknownOption() {
        Assertions.assertThatExceptionOfType(CommandLine.ParameterException.class)
                .isThrownBy(() -> FsCrawlerCli.commandParser(new String[] {"--unknown"}));
    }

    @Test
    void commandParserRejectsMissingLoopValue() {
        Assertions.assertThatExceptionOfType(CommandLine.ParameterException.class)
                .isThrownBy(() -> FsCrawlerCli.commandParser(new String[] {"--loop"}));
    }

    @Test
    void commandParserRejectsNonNumericLoopValue() {
        Assertions.assertThatExceptionOfType(CommandLine.ParameterException.class)
                .isThrownBy(() -> FsCrawlerCli.commandParser(new String[] {"--loop", "invalid"}));
    }

    @Test
    void commandParserWithFullOptions() {
        String[] args = {
            "--config_dir", metadataDir.toString(), "--loop", "0", "--rest", "--upgrade", "--restart", "jobName"
        };
        FsCrawlerCli.FsCrawlerCommand command = FsCrawlerCli.commandParser(args);
        Assertions.assertThat(command).isNotNull();
        Assertions.assertThat(command.configDir).isEqualTo(metadataDir.toString());
        Assertions.assertThat(command.loop).isZero();
        Assertions.assertThat(command.rest).isTrue();
        Assertions.assertThat(command.upgrade).isTrue();
        Assertions.assertThat(command.restart).isTrue();
        Assertions.assertThat(command.silent).isFalse();
        Assertions.assertThat(command.jobName.get(0)).isEqualTo("jobName");
    }

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void commandParserForHelp() {
        PrintStream originalOut = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(out);
            Assertions.assertThat(FsCrawlerCli.commandParser(new String[] {"--help"}))
                    .isNull();
        } finally {
            System.setOut(originalOut);
        }
        Assertions.assertThat(output.toString(StandardCharsets.UTF_8))
                .contains(
                        "fscrawler",
                        "<jobName>",
                        "--config_dir",
                        "--api_key",
                        "--username",
                        "--loop",
                        "--restart",
                        "--rest",
                        "--upgrade",
                        "--setup",
                        "--list",
                        "--debug",
                        "--trace",
                        "--silent",
                        "--help");
    }

    @Test
    void commandParserSilentModeNoJob() {
        String[] args = {"--silent"};
        FsCrawlerCli.FsCrawlerCommand command = FsCrawlerCli.commandParser(args);
        Assertions.assertThat(command).isNotNull();
        Assertions.assertThat(command.silent).isTrue();
    }

    @Test
    void commandParserSilentModeWithJob() {
        String[] args = {"--silent", "jobName"};
        FsCrawlerCli.FsCrawlerCommand command = FsCrawlerCli.commandParser(args);
        Assertions.assertThat(command).isNotNull();
        Assertions.assertThat(command.silent).isTrue();
        Assertions.assertThat(command.jobName.get(0)).isEqualTo("jobName");
    }
}
