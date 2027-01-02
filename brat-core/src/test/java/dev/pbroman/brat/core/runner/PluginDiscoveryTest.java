/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.core.runner;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.pbroman.brat.core.api.handler.HttpRequestHandler;
import dev.pbroman.brat.core.api.interpolation.BratFunction;
import dev.pbroman.brat.core.api.interpolation.RequestDefinitionInterpolator;
import dev.pbroman.brat.core.data.HttpRequestDefinition;
import dev.pbroman.brat.core.data.RequestOptions;
import dev.pbroman.brat.core.data.result.HttpResponse;
import dev.pbroman.brat.core.exception.BratException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PluginDiscoveryTest {

    /**
     * A loader that sees one fixture directory's {@code META-INF/services} on top of the test
     * classpath — a plugin jar, without needing a jar. The fixture directories are deliberately not
     * classpath roots themselves, so nothing here is discoverable by accident elsewhere.
     */
    private static ClassLoader loaderOver(String fixtureDirectory) {
        return new URLClassLoader(new URL[] {fixture(fixtureDirectory)}, PluginDiscoveryTest.class.getClassLoader());
    }

    private static URL fixture(String directory) {
        return PluginDiscoveryTest.class.getClassLoader().getResource(directory + "/");
    }

    /** Declared by the fixture's service file; must be public with a no-argument constructor. */
    /** Declared in the plugin fixture, so a builder test can prove a handler arrives by discovery. */
    public static final class DiscoverableHandler implements HttpRequestHandler {

        @Override
        public String name() {
            return "discovered-handler";
        }

        @Override
        public HttpResponse performRequest(HttpRequestDefinition requestDefinition, RequestOptions options) {
            return new HttpResponse(200, java.util.Map.of(), "discovered");
        }
    }

    /**
     * Declared in the interpolator fixture, so a builder test can prove that a definition
     * interpolator arrives by discovery too, as a request handler does.
     */
    public static final class DiscoverableInterpolator implements RequestDefinitionInterpolator<HttpRequestDefinition> {

        /** The URL every definition this interpolates comes back with. */
        public static final String URL = "http://replaced/by-discovery";

        @Override
        public Class<HttpRequestDefinition> definitionType() {
            return HttpRequestDefinition.class;
        }

        @Override
        public HttpRequestDefinition interpolated(
                HttpRequestDefinition target,
                dev.pbroman.brat.core.api.interpolation.Interpolation interpolation,
                dev.pbroman.brat.core.data.runtime.RuntimeData runtimeData) {
            return new HttpRequestDefinition(URL, target.getMethod(), null, null, null, java.util.Map.of());
        }
    }

    public static final class DiscoverableFunction implements BratFunction {

        @Override
        public String name() {
            return "discovered";
        }

        @Override
        public String apply(List<String> args) {
            return "discovered";
        }
    }

    @Test
    void discover_findsAnImplementationTheLoaderDeclares() {
        // when
        var found = PluginDiscovery.discover(BratFunction.class, loaderOver("plugin-fixture"));

        // then
        assertThat(found).hasSize(1).first().isInstanceOf(DiscoverableFunction.class);
    }

    @Test
    void discover_returnsEmptyWhenNothingIsDeclared() {
        // when — the ordinary case: no plugins installed
        var found = PluginDiscovery.discover(BratFunction.class, PluginDiscoveryTest.class.getClassLoader());

        // then
        assertThat(found).isEmpty();
    }

    @Test
    void discover_throwsNamingTheProviderThatCannotBeLoaded() {
        // when / then — a broken plugin fails while the runner is being built, not mid-run
        assertThatThrownBy(() -> PluginDiscovery.discover(BratFunction.class, loaderOver("broken-plugin-fixture")))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("NoSuchPluginClass");
    }

    @Test
    void discover_namesTheFileDeclaringTheProviderThatCannotBeLoaded() {
        // given - two plugins, of which one is broken
        var loader = new URLClassLoader(
                new URL[] {fixture("plugin-fixture"), fixture("broken-plugin-fixture")},
                PluginDiscoveryTest.class.getClassLoader());

        // when / then
        assertThatThrownBy(() -> PluginDiscovery.discover(BratFunction.class, loader))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("/broken-plugin-fixture/META-INF/services/")
                .hasMessageNotContaining("/plugin-fixture/");
    }

    @Test
    void discover_throwsNamingAMissingClassAProviderDependsOn() {
        // given - what the JVM throws for a provider whose superclass is not there, which does not name the
        // provider
        var loader =
                new URLClassLoader(
                        new URL[] {fixture("broken-plugin-fixture"), fixture("plugin-fixture")},
                        PluginDiscoveryTest.class.getClassLoader()) {
                    @Override
                    protected Class<?> findClass(String name) {
                        throw new NoClassDefFoundError("com/acme/MissingLibrary");
                    }
                };

        // when / then
        assertThatThrownBy(() -> PluginDiscovery.discover(BratFunction.class, loader))
                .isInstanceOf(BratException.class)
                .hasMessageContaining("NoClassDefFoundError: com/acme/MissingLibrary")
                .hasMessageContaining("/broken-plugin-fixture/META-INF/services/")
                .hasMessageContaining("/plugin-fixture/META-INF/services/");
    }

    @Test
    void discover_throwsForANullService() {
        // when / then
        assertThatThrownBy(() -> PluginDiscovery.discover(null, PluginDiscoveryTest.class.getClassLoader()))
                .isInstanceOf(BratException.class);
    }

    @Test
    void discover_throwsForANullClassLoader() {
        // when / then — a null would mean the bootstrap loader, which finds nothing and would be
        // indistinguishable from "no plugins installed"
        assertThatThrownBy(() -> PluginDiscovery.discover(BratFunction.class, null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void collect_ordersCoreThenAddedThenDiscovered() {
        // given
        var core = BratFunction.of("core", args -> "core");
        var added = BratFunction.of("added", args -> "added");

        // when
        var all = PluginDiscovery.collect(
                List.of(core), List.of(added), BratFunction.class, loaderOver("plugin-fixture"));

        // then - the order every registry and dispatcher overrides by
        assertThat(all).hasSize(3);
        assertThat(all.get(0)).isSameAs(core);
        assertThat(all.get(1)).isSameAs(added);
        assertThat(all.get(2)).isInstanceOf(DiscoverableFunction.class);
    }

    @Test
    void collect_acceptsEmptySources() {
        // when
        var all = PluginDiscovery.collect(
                List.of(), List.of(), BratFunction.class, PluginDiscoveryTest.class.getClassLoader());

        // then
        assertThat(all).isEmpty();
    }

    @Test
    void collect_returnsAnUnmodifiableListThatRetainsNeitherArgument() {
        // given
        var core = new ArrayList<BratFunction>(List.of(BratFunction.of("core", args -> "core")));
        var added = new ArrayList<BratFunction>();

        // when
        var all = PluginDiscovery.collect(core, added, BratFunction.class, PluginDiscoveryTest.class.getClassLoader());
        core.add(BratFunction.of("late", args -> "late"));
        added.add(BratFunction.of("later", args -> "later"));

        // then
        assertThat(all).hasSize(1);
        assertThatThrownBy(() -> all.add(BratFunction.of("x", args -> "x")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void collect_throwsForANullArgument() {
        // given
        var loader = PluginDiscoveryTest.class.getClassLoader();

        // when / then
        assertThatThrownBy(() -> PluginDiscovery.collect(null, List.of(), BratFunction.class, loader))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> PluginDiscovery.collect(List.of(), null, BratFunction.class, loader))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> PluginDiscovery.collect(List.of(), List.of(), null, loader))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> PluginDiscovery.collect(List.of(), List.of(), BratFunction.class, null))
                .isInstanceOf(BratException.class);
    }

    @Test
    void collect_failsLikeDiscoverForABrokenPlugin() {
        // when / then
        assertThatThrownBy(() -> PluginDiscovery.collect(
                        List.of(), List.of(), BratFunction.class, loaderOver("broken-plugin-fixture")))
                .isInstanceOf(BratException.class);
    }

    @Test
    void collect_throwsForANullImplementation() {
        // given
        var loader = PluginDiscoveryTest.class.getClassLoader();
        var withNull = Arrays.asList(BratFunction.of("core", args -> "core"), null);

        // when / then
        assertThatThrownBy(() -> PluginDiscovery.collect(withNull, List.of(), BratFunction.class, loader))
                .isInstanceOf(BratException.class);
        assertThatThrownBy(() -> PluginDiscovery.collect(List.of(), withNull, BratFunction.class, loader))
                .isInstanceOf(BratException.class);
    }
}
