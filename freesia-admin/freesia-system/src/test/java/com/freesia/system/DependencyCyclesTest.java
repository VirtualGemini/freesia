package com.freesia.system;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyCyclesTest {
    private record Edge(String from, String to) {
        @Override public String toString() { return from + " -> " + to; }
    }

    @Test
    void onlyEdgesWithAReturnPathAreCyclic() {
        var edges = Set.of(new Edge("client", "a"), new Edge("a", "b"), new Edge("b", "c"),
                new Edge("c", "a"), new Edge("a", "c"), new Edge("c", "leaf"), new Edge("a", "a"));
        assertThat(cyclicEdges(edges, Function.identity())).containsExactlyInAnyOrder(
                "a -> b", "b -> c", "c -> a", "a -> c");
    }

    @Test
    void aggregationCanExposeACycleWithoutAClassCycle() {
        var edges = Set.of(new Edge("a.First", "b.Second"), new Edge("b.Third", "a.Fourth"));
        assertThat(cyclicEdges(edges, Function.identity())).isEmpty();
        assertThat(cyclicEdges(edges, DependencyCyclesTest::packageOf)).containsExactly("a -> b", "b -> a");
    }

    @Test
    void capabilitiesCanFormACycleEvenWithOneWayPackageDependencies() {
        var edges = Set.of(
                new Edge("system.iam.internal.session.service.Sessions", "system.iam.internal.account.query.AccountQueries"),
                new Edge("system.iam.internal.account.controller.AccountController", "system.iam.internal.session.service.Sessions"));
        assertThat(cyclicEdges(edges, DependencyCyclesTest::packageOf)).isEmpty();
        assertThat(cyclicEdges(edges, DependencyCyclesTest::capability))
                .containsExactlyInAnyOrder("iam.account -> iam.session", "iam.session -> iam.account");
    }

    @Test
    void productionHasNoDependencyCyclesOrApiBackReferences() {
        Set<Edge> dependencies = projectDependencies(ProductionClasses.production);
        var violations = new TreeSet<String>();
        cyclicEdges(dependencies, Function.identity()).forEach(edge -> violations.add("class " + edge));
        cyclicEdges(dependencies, DependencyCyclesTest::packageOf).forEach(edge -> violations.add("package " + edge));
        cyclicEdges(dependencies, DependencyCyclesTest::capability).forEach(edge -> violations.add("capability " + edge));
        for (var edge : dependencies) {
            if (edge.from.matches("system\\.\\w+\\.api\\..+") && edge.to.contains(".internal.")) {
                violations.add("api " + edge);
            }
        }
        assertThat(violations).as("Dependency cycles and API back-references").isEmpty();
    }

    private static Set<Edge> projectDependencies(JavaClasses production) {
        var edges = new HashSet<Edge>();
        for (var origin : production) {
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                var target = dependency.getTargetClass();
                if (production.contain(target.getName())) edges.add(new Edge(topLevel(origin), topLevel(target)));
            }
        }
        return edges;
    }

    private static String topLevel(JavaClass type) {
        while (type.getEnclosingClass().isPresent()) type = type.getEnclosingClass().orElseThrow();
        return type.getName().substring("com.freesia.".length());
    }

    private static String packageOf(String type) {
        return type.substring(0, type.lastIndexOf('.'));
    }

    private static String capability(String type) {
        var parts = type.split("\\.", 5);
        return parts.length == 5 && parts[0].equals("system") && parts[2].equals("internal")
                ? parts[1] + "." + parts[3] : null;
    }

    // An edge A -> B belongs to a cycle iff B reaches A. Ignore references within one projected node.
    private static Set<String> cyclicEdges(Set<Edge> dependencies, Function<String, String> project) {
        Map<String, Set<String>> graph = new HashMap<>();
        for (var edge : dependencies) {
            String from = project.apply(edge.from), to = project.apply(edge.to);
            if (from != null && to != null && !from.equals(to)) {
                graph.computeIfAbsent(from, ignored -> new HashSet<>()).add(to);
            }
        }
        var cycles = new TreeSet<String>();
        graph.forEach((from, targets) -> {
            for (String to : targets) {
                if (reaches(graph, to, from)) cycles.add(new Edge(from, to).toString());
            }
        });
        return cycles;
    }

    private static boolean reaches(Map<String, Set<String>> graph, String start, String target) {
        var pending = new ArrayDeque<String>();
        var seen = new HashSet<String>();
        pending.add(start);
        while (!pending.isEmpty()) {
            String node = pending.remove();
            if (node.equals(target)) return true;
            if (seen.add(node)) pending.addAll(graph.getOrDefault(node, Set.of()));
        }
        return false;
    }
}
