/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration.stub;

/**
 * What a stub request answers with — a protocol's own response type, which never leaves its handler.
 *
 * @param echoed what the request asked to be echoed
 * @param length how long it was, so a suite has a second thing to assert on
 */
public record StubResponse(String echoed, int length) {}
