/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.loader;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourcePositionTest {

    @Test
    void toString_rendersLineAndColumn() {
        // when / then
        assertThat(new SourcePosition(3, 7)).hasToString("line 3, column 7");
    }

    @Test
    void toString_rendersEachStepOfTheChainAfterAComma() {
        // given
        var position = new SourcePosition(6, 7).via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // when / then
        assertThat(position).hasToString("line 6, column 7, inherited by the request at line 14, column 5");
    }

    @Test
    void via_leavesThePositionItWasCalledOnUnchanged() {
        // given
        var written = new SourcePosition(6, 7);

        // when
        var carried = written.via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // then
        assertThat(written.via()).isEmpty();
        assertThat(carried.via()).hasSize(1);
    }

    @Test
    void render_leavesOutTheFileOfTheDocumentTheErrorLeadsWith() {
        // given
        var position = new SourcePosition(6, 7).via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // when / then
        assertThat(position.render("file:/work/users.brat.yaml", "file:/work/users.brat.yaml"))
                .isEqualTo("line 6, column 7, inherited by the request at line 14, column 5");
    }

    @Test
    void render_namesTheFileOfAStepInAnotherDocument() {
        // given - a template's value, used in the suite being loaded
        var position = new SourcePosition(9, 5)
                .inFile("file:/work/templates/temp-user.brat-template.yaml")
                .via(TemplateExpander.USED, new SourcePosition(4, 5));

        // when
        var result = position.render("file:/work/users.brat.yaml", "file:/work/templates/temp-user.brat-template.yaml");

        // then
        assertThat(result).isEqualTo("line 9, column 5, used at file:/work/users.brat.yaml line 4, column 5");
    }

    @Test
    void render_namesThePositionsOwnFileWhenItIsNotTheLead() {
        // given
        var position = new SourcePosition(9, 5).inFile("file:/work/templates/temp-user.brat-template.yaml");

        // when
        var result = position.render("file:/work/users.brat.yaml", "file:/work/users.brat.yaml");

        // then
        assertThat(result).isEqualTo("file:/work/templates/temp-user.brat-template.yaml line 9, column 5");
    }

    @Test
    void render_namesNoFileWhenTheDocumentBeingLoadedHasNoName() {
        // given
        var position = new SourcePosition(6, 7).via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // when / then
        assertThat(position.render(null, null))
                .isEqualTo("line 6, column 7, inherited by the request at line 14, column 5");
    }

    @Test
    void fileOr_isThePositionsFileOrTheOriginWhenItHasNone() {
        // then
        assertThat(new SourcePosition(1, 1).fileOr("file:/work/users.brat.yaml"))
                .isEqualTo("file:/work/users.brat.yaml");
        assertThat(new SourcePosition(1, 1).inFile("file:/t.brat-template.yaml").fileOr("file:/work/users.brat.yaml"))
                .isEqualTo("file:/t.brat-template.yaml");
    }

    @Test
    void inFile_keepsLineColumnAndChain() {
        // given
        var position = new SourcePosition(6, 7).via(SuiteDefaults.INHERITED_BY, new SourcePosition(14, 5));

        // when
        var result = position.inFile("file:/t.brat-template.yaml");

        // then
        assertThat(result.file()).isEqualTo("file:/t.brat-template.yaml");
        assertThat(result.line()).isEqualTo(6);
        assertThat(result.column()).isEqualTo(7);
        assertThat(result.via()).isEqualTo(position.via());
        assertThat(position.file()).isNull();
    }
}
