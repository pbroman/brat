/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.data;

import dev.pbroman.brat.core.exception.BratException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Binds the value of an HTTP body's {@code json:} key: any value as it was composed, but never
 * {@code null}, since binding cannot tell an explicit {@code null} from an absent key, and the absent key
 * is how the other body kinds are told apart.
 */
final class JsonBodyValueDeserializer extends ValueDeserializer<Object> {

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) {
        return context.readValue(parser, Object.class);
    }

    @Override
    public Object getNullValue(DeserializationContext context) {
        throw new BratException("A json body needs a value. To send a bare JSON null, write raw: \"null\"");
    }

    @Override
    public Object getAbsentValue(DeserializationContext context) {
        return null;
    }
}
