/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.cli;

import java.util.Map;
import java.util.Stack;

import picocli.CommandLine.IParameterPreprocessor;
import picocli.CommandLine.Model.ArgSpec;
import picocli.CommandLine.Model.CommandSpec;

/** The forms {@code --dry-run} lists a plan in; the constants are the values the option takes. */
enum DryRun {

    /** As the run's report lays it out: what {@code --dry-run} alone means. */
    tree,

    /** One path per line: {@code --dry-run=paths}. */
    paths;

    /**
     * Reads a value for {@code --dry-run} only when it is attached with {@code =}, so that in
     * {@code brat run --dry-run orders.brat.yaml} the next argument stays the suite.
     */
    static final class AttachedValueOnly implements IParameterPreprocessor {

        private static final String SEPARATOR = "separator";
        private static final String ATTACHED = "=";

        /**
         * Sets the option to {@link DryRun#tree} and leaves {@code args} alone when no value is attached;
         * otherwise leaves the value for picocli to read.
         *
         * @param args the arguments still to be parsed, the next on top
         * @param commandSpec the command
         * @param argSpec the option
         * @param info what picocli says about the option as given
         * @return whether the option has its value
         */
        @Override
        public boolean preprocess(
                Stack<String> args, CommandSpec commandSpec, ArgSpec argSpec, Map<String, Object> info) {
            if (ATTACHED.equals(info.get(SEPARATOR))) {
                return false;
            }
            argSpec.setValue(tree);
            return true;
        }
    }
}
