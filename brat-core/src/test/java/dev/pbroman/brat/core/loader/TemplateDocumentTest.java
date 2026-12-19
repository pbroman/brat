/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateDocumentTest {

    @Test
    void constructor_keepsContentAndOrigin() {
        // when
        var document = new TemplateDocument("requests: []\n", "classpath:brat/templates/x.brat-template.yaml");

        // then
        assertThat(document.content()).isEqualTo("requests: []\n");
        assertThat(document.origin()).isEqualTo("classpath:brat/templates/x.brat-template.yaml");
    }

    @Test
    void constructor_acceptsEmptyContent() {
        // when - an empty template is the loader's to report, naming the template
        var document = new TemplateDocument("", "file:/t/x.brat-template.yaml");

        // then
        assertThat(document.content()).isEmpty();
    }

    @Test
    void constructor_throwsForNullContent() {
        // then
        assertThatThrownBy(() -> new TemplateDocument(null, "file:/t/x.brat-template.yaml"))
                .isInstanceOf(BratException.class);
    }

    @Test
    void constructor_throwsForANullOrBlankOrigin() {
        // then
        assertThatThrownBy(() -> new TemplateDocument("requests: []\n", null)).isInstanceOf(BratException.class);
        assertThatThrownBy(() -> new TemplateDocument("requests: []\n", " ")).isInstanceOf(BratException.class);
    }
}
