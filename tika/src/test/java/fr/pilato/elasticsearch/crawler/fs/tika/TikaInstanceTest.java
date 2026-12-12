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
package fr.pilato.elasticsearch.crawler.fs.tika;

import com.carrotsearch.randomizedtesting.jupiter.RandomizedTest;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettings;
import fr.pilato.elasticsearch.crawler.fs.settings.FsSettingsLoader;
import fr.pilato.elasticsearch.crawler.fs.test.framework.AbstractFSCrawlerTestCase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.apache.tika.config.TimeoutLimits;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.pages.TextPolicy;
import org.apache.tika.parser.pdf.PDFParser;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link TikaInstance}. These run without Tesseract installed, unlike the behavioural OCR tests in
 * {@link TikaDocParserTest}.
 */
class TikaInstanceTest extends AbstractFSCrawlerTestCase {

    @Test
    void mapPdfOcrStrategyDefaultsToAutoWhenNull() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy(null)).isEqualTo(TextPolicy.AUTO);
    }

    @Test
    void mapPdfOcrStrategyNoOcrExtractsTextOnly() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("no_ocr")).isEqualTo(TextPolicy.EXTRACT);
    }

    @Test
    void mapPdfOcrStrategyAuto() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("auto")).isEqualTo(TextPolicy.AUTO);
    }

    @Test
    void mapPdfOcrStrategyOcrOnly() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("ocr_only")).isEqualTo(TextPolicy.OCR);
    }

    @Test
    void mapPdfOcrStrategyOcrAndText() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("ocr_and_text")).isEqualTo(TextPolicy.EXTRACT_AND_OCR);
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("ocr_and_text_extraction"))
                .isEqualTo(TextPolicy.EXTRACT_AND_OCR);
    }

    @Test
    void mapPdfOcrStrategyUnknownValueFallsBackToAuto() {
        Assertions.assertThat(TikaInstance.mapPdfOcrStrategy("not-a-strategy")).isEqualTo(TextPolicy.AUTO);
    }

    @Test
    void setPdfOcrStrategyAppliesTextPolicyToPdfParserConfig() {
        PDFParser pdfParser = new PDFParser();
        TikaInstance.setPdfOcrStrategy(pdfParser, "ocr_only");
        Assertions.assertThat(pdfParser.getPDFParserConfig().getPages().getText())
                .isEqualTo(TextPolicy.OCR);
    }

    @Test
    void customTikaConfigAppliesConfiguredTimeoutLimitsToEachParseContext() throws IOException {
        String filename = RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 12)
                        .toLowerCase(Locale.ROOT)
                + ".json";
        Path configFile = testTmpDir.resolve(filename);
        Files.writeString(configFile, """
                {
                  "parse-context": {
                    "timeout-limits": {
                      "totalTaskTimeoutMillis": 288800000,
                      "progressTimeoutMillis": 120000
                    }
                  }
                }
                """);

        FsSettings fsSettings = FsSettingsLoader.load();
        fsSettings.getFs().setTikaConfigPath(configFile.toString());

        TikaInstance tikaInstance = new TikaInstance(fsSettings.getFs());
        String password = RandomizedTest.randomBoolean(randomizedRandomForTests)
                ? RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 4, 10)
                : null;
        ParseContext firstContext = tikaInstance.createParseContext(null);
        ParseContext secondContext = tikaInstance.createParseContext(password);

        Assertions.assertThat(firstContext).isNotSameAs(secondContext);
        for (ParseContext parseContext : new ParseContext[] {firstContext, secondContext}) {
            TimeoutLimits timeoutLimits = parseContext.get(TimeoutLimits.class);
            Assertions.assertThat(timeoutLimits).isNotNull();
            Assertions.assertThat(timeoutLimits.getTotalTaskTimeoutMillis()).isEqualTo(288800000L);
            Assertions.assertThat(timeoutLimits.getProgressTimeoutMillis()).isEqualTo(120000L);
        }
    }

    @Test
    void customTikaConfigWithoutTimeoutLimitsLeavesEntryAbsent() throws IOException {
        String filename = RandomizedTest.randomAsciiLettersOfLengthBetween(randomizedRandomForTests, 6, 12)
                        .toLowerCase(Locale.ROOT)
                + ".json";
        Path configFile = testTmpDir.resolve(filename);
        Files.writeString(configFile, "{}");

        FsSettings fsSettings = FsSettingsLoader.load();
        fsSettings.getFs().setTikaConfigPath(configFile.toString());

        TikaInstance tikaInstance = new TikaInstance(fsSettings.getFs());
        Assertions.assertThat(tikaInstance.createParseContext(null).get(TimeoutLimits.class))
                .isNull();
    }
}
