package io.github.ralfspoeth.greyson.comparison.graph;

import io.github.ralfspoeth.graph.Graph;
import io.github.ralfspoeth.graph.Graph.Edge;
import io.github.ralfspoeth.graph.MutableGraph;
import io.github.ralfspoeth.graph.Traversal;
import io.github.ralfspoeth.graph.query.LabelSyntax;
import io.github.ralfspoeth.graph.query.NodeSyntax;
import io.github.ralfspoeth.graph.query.PathPattern;
import io.github.ralfspoeth.greyson.comparison.graph.Step.Index;
import io.github.ralfspoeth.greyson.comparison.graph.Step.Member;
import io.github.ralfspoeth.json.Greyson;
import io.github.ralfspoeth.json.data.*;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** JsonTree, and how the plain graph API answers the usual questions about a document */
class JsonTreeTest {

    // Greyson

    private static JsonValue parse(String json) {
        try {
            return Greyson.readValue(new StringReader(json)).orElseThrow();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static MutableGraph<JsonNode<JsonValue>, Step> graph(JsonValue json) {
        return JsonTree.of(json,
                v -> v instanceof JsonArray(List<JsonValue> elements) ? elements : null,
                v -> v instanceof JsonObject(Map<String, JsonValue> members) ? members.entrySet() : null);
    }

    // Jackson; its node type has the same simple name as ours, hence fully qualified

    private static MutableGraph<JsonNode<com.fasterxml.jackson.databind.JsonNode>, Step> jackson(String json) {
        try {
            return JsonTree.of(new ObjectMapper().readTree(json),
                    n -> n.isArray() ? n : null,
                    n -> n.isObject() ? n.properties() : null);
        } catch (JsonProcessingException e) {
            throw new AssertionError(e);
        }
    }

    // Gson

    private static MutableGraph<JsonNode<JsonElement>, Step> gson(String json) {
        return JsonTree.of(JsonParser.parseString(json),
                e -> e.isJsonArray() ? e.getAsJsonArray() : null,
                e -> e.isJsonObject() ? e.getAsJsonObject().entrySet() : null);
    }

    // the usual questions, answered by the graph

    private static <J> JsonNode<J> root(Graph<JsonNode<J>, Step> g) {
        return g.source().orElseThrow();
    }

    private static <J> Optional<JsonNode<J>> at(Graph<JsonNode<J>, Step> g, Step... steps) {
        Optional<JsonNode<J>> node = Optional.of(root(g));
        for (var step : steps) {
            node = node.flatMap(n -> g.successorsOf(n).stream()
                    .filter(e -> e.label().equals(step)).map(Edge::to).findFirst());
        }
        return node;
    }

    private static <J> List<Step> stepsTo(Graph<JsonNode<J>, Step> g, JsonNode<J> node) {
        return g.shortestPath(root(g), node).orElseThrow().labels();
    }

    private static <J> List<J> leafValues(Graph<JsonNode<J>, Step> g) {
        return g.sinks().stream().filter(n -> n instanceof JsonNode.Leaf<J>).map(JsonNode::value).toList();
    }

    /** back to Greyson, from the structure only: leaves are taken from the graph, containers rebuilt */
    private static JsonValue toJson(Graph<JsonNode<JsonValue>, Step> g, JsonNode<JsonValue> node) {
        return switch (node) {
            case JsonNode.Leaf<JsonValue> leaf -> leaf.value();
            case JsonNode.ObjectNode<JsonValue> _ -> {
                var members = new HashMap<String, JsonValue>();
                for (var e : g.successorsOf(node)) {
                    members.put(((Member) e.label()).name(), toJson(g, e.to()));
                }
                yield new JsonObject(members);
            }
            case JsonNode.ArrayNode<JsonValue> _ ->
                    new JsonArray(g.successorsOf(node).stream().map(e -> toJson(g, e.to())).toList());
        };
    }

    /**
     * the document as the graph sees it, whatever the parser: the steps to each node,
     * and what is there: an object, an array, or a leaf's JSON text
     */
    private static <J> Map<List<Step>, String> shape(Graph<JsonNode<J>, Step> g, Function<? super J, String> json) {
        var result = new HashMap<List<Step>, String>();
        for (var node : g.nodes()) {
            result.put(stepsTo(g, node), switch (node) {
                case JsonNode.ObjectNode<J> _ -> "{}";
                case JsonNode.ArrayNode<J> _ -> "[]";
                case JsonNode.Leaf<J> leaf -> json.apply(leaf.value());
            });
        }
        return result;
    }

    private static final String PROJECT_TEXT = """
            {"name": "graph", "version": 1,
             "deps": [{"name": "basix", "version": 1}, {"name": "junit", "version": 6}]}
            """;

    private static final JsonValue PROJECT = parse(PROJECT_TEXT);

    @Test
    void jacksonAndGsonGiveTheSameGraphAsGreyson() {
        var greyson = shape(graph(PROJECT), JsonValue::json);
        assertEquals(10, greyson.size());
        assertEquals("\"junit\"", greyson.get(List.of(new Member("deps"), new Index(1), new Member("name"))));
        assertEquals(greyson, shape(jackson(PROJECT_TEXT), Object::toString));
        assertEquals(greyson, shape(gson(PROJECT_TEXT), Object::toString));
    }

    @Test
    void eachNodeKeepsTheParsersOwnNode() {
        var g = jackson(PROJECT_TEXT);
        com.fasterxml.jackson.databind.JsonNode junit = at(g, new Member("deps"), new Index(1)).orElseThrow().value();
        assertEquals(6, junit.get("version").asInt());          // Jackson's API at hand

        var h = gson(PROJECT_TEXT);
        JsonElement name = at(h, new Member("name")).orElseThrow().value();
        assertEquals("graph", name.getAsString());               // Gson's API at hand
    }

    @Test
    void sharedParserObjectsStillGetOneNodePerPosition() {
        // both parsers return one and the same object for every null in a document
        var text = "[null, null, {\"a\": null}]";
        assertOneNodePerPosition(jackson(text));
        assertOneNodePerPosition(gson(text));
    }

    private static <J> void assertOneNodePerPosition(Graph<JsonNode<J>, Step> g) {
        assertEquals(5, g.size());
        var first = at(g, new Index(0)).orElseThrow();
        var second = at(g, new Index(1)).orElseThrow();
        var third = at(g, new Index(2), new Member("a")).orElseThrow();
        assertSame(first.value(), second.value());
        assertSame(first.value(), third.value());
        assertEquals(3, Set.of(first, second, third).size());
    }

    // path patterns over a document, like a small JSONPath

    /** {@code member: 'name'} or {@code index: 5}; {@code member: *} and {@code index: *} for any */
    private static final LabelSyntax<Step> STEPS = text -> {
        var kindAndValue = text.split(":", 2);
        if (kindAndValue.length < 2) throw new IllegalArgumentException("expected member: 'name' or index: n");
        var kind = kindAndValue[0].strip();
        var value = kindAndValue[1].strip();
        return switch (kind) {
            case "member" -> value.equals("*")
                    ? s -> s instanceof Member
                    : new Member(LabelSyntax.unquote(value))::equals;
            case "index" -> value.equals("*")
                    ? s -> s instanceof Index
                    : new Index(Integer.parseInt(value))::equals;
            default -> throw new IllegalArgumentException("expected member or index, not " + kind);
        };
    };

    private static List<JsonValue> find(Graph<JsonNode<JsonValue>, Step> g, String pattern) {
        return PathPattern.compile(pattern, STEPS).find(g, root(g)).stream().map(JsonNode::value).toList();
    }

    @Test
    void pathPatterns() {
        var g = graph(PROJECT);
        assertEquals(List.of(Basic.of("basix"), Basic.of("junit")),
                find(g, "-[member: 'deps']-> -[index: *]-> -[member: 'name']->"));
        assertEquals(List.of(Basic.of(6)),
                find(g, "-[member: deps]-> -[index: 1]-> -[member: version]->"));
        // every "name" anywhere in the document, like JSONPath's $..name
        assertEquals(List.of(Basic.of("graph"), Basic.of("basix"), Basic.of("junit")),
                find(g, "(-[member: *]-> | -[index: *]->)* -[member: name]->"));
        // up again: from each version to the object holding it, then to that object's name
        var versions = PathPattern.compile("-[member: *|index: *]->* -[member: version]->", STEPS).find(g, root(g));
        var names = PathPattern.compile("<-[member: version]- -[member: name]->", STEPS).find(g, versions);
        assertEquals(Set.of(Basic.of("graph"), Basic.of("basix"), Basic.of("junit")),
                Set.copyOf(names.stream().map(JsonNode::value).toList()));
    }

    /** "object", "array", "leaf" for the kind of node; "= json" for a value */
    private static final NodeSyntax<JsonNode<JsonValue>> VALUES = text -> switch (text) {
        case "object" -> JsonNode.ObjectNode.class::isInstance;
        case "array" -> JsonNode.ArrayNode.class::isInstance;
        case "leaf" -> JsonNode.Leaf.class::isInstance;
        default -> {
            if (!text.startsWith("=")) throw new IllegalArgumentException("expected object, array, leaf or = value");
            var value = parse(text.substring(1));
            yield n -> n.value().equals(value);
        }
    };

    @Test
    void nodeConditions() {
        var g = graph(PROJECT);
        // the names of the dependencies in version 6: down to each version, check it, and up again
        var p = PathPattern.compile(
                "-[member: deps]-> -[index: *]-> -[member: version]-> (= 6) <-[member: version]- -[member: name]->",
                VALUES, STEPS);
        assertEquals(List.of(Basic.of("junit")), p.find(g, root(g)).stream().map(JsonNode::value).toList());
        // the names held by objects in arrays
        var q = PathPattern.compile("-[member: *|index: *]->* (array) -[index: *]-> (object) -[member: name]->",
                VALUES, STEPS);
        assertEquals(List.of(Basic.of("basix"), Basic.of("junit")),
                q.find(g, root(g)).stream().map(JsonNode::value).toList());
    }

    @Test
    void pathPatternsBuiltWithoutText() {
        var g = graph(PROJECT);
        var depNames = PathPattern.<JsonNode<?>, Step>builder()
                .forward(Predicate.isEqual(new Member("deps")))
                .forward(Index.class::isInstance)
                .forward(Predicate.isEqual(new Member("name")))
                .build();
        assertEquals(List.of(Basic.of("basix"), Basic.of("junit")),
                depNames.find(g, root(g)).stream().map(JsonNode::value).toList());
        assertEquals(find(g, "-[member: 'deps']-> -[index: *]-> -[member: 'name']->"),
                depNames.find(g, root(g)).stream().map(JsonNode::value).toList());

        var allNames = PathPattern.<JsonNode<?>, Step>builder()      // $..name
                .forward().zeroOrMore()
                .forward(Predicate.isEqual(new Member("name")))
                .build();
        assertEquals(List.of(Basic.of("graph"), Basic.of("basix"), Basic.of("junit")),
                allNames.find(g, root(g)).stream().map(JsonNode::value).toList());
    }

    @Test
    void stepsWithUnusualNames() {
        var g = graph(parse("{\"it's\": {\"a|b]\": 1}}"));
        assertEquals(List.of(Basic.of(1)), find(g, "-[member: 'it''s']-> -[member: 'a|b]']->"));
    }

    @Test
    void misspelledStepsFailEarly() {
        var e = assertThrows(java.util.regex.PatternSyntaxException.class,
                () -> PathPattern.compile("-[member: deps]-> -[idx: 1]->", STEPS));
        assertEquals(20, e.getIndex());
    }

    @Test
    void structure() {
        var g = graph(PROJECT);
        assertEquals(10, g.size());
        assertEquals(9, g.edgeCount());
        assertEquals(1, g.sources().size());
        assertInstanceOf(JsonNode.ObjectNode.class, root(g));
        assertSame(PROJECT, root(g).value());
        assertFalse(g.hasCycles());
        assertEquals(4, g.layers().size(), "the depth of the document");
    }

    @Test
    void roundTrip() {
        for (var json : List.of(PROJECT, parse("[]"), parse("{}"), parse("42"), parse("null"),
                parse("[[1, [2, [3]]], {\"a\": {}, \"b\": [null, true]}]"))) {
            var g = graph(json);
            assertEquals(json, toJson(g, root(g)), json.json());
        }
    }

    @Test
    void equalValuesAreDifferentNodes() {
        var g = graph(PROJECT);
        var ones = g.sinks().stream().filter(n -> n.value().equals(Basic.of(1))).toList();
        assertEquals(2, ones.size());
        assertNotSame(ones.get(0), ones.get(1));
        assertEquals(Set.of(List.of(new Member("version")), List.of(new Member("deps"), new Index(0), new Member("version"))),
                Set.copyOf(ones.stream().map(n -> stepsTo(g, n)).toList()));
    }

    @Test
    void emptyContainersAreSinksButNotLeaves() {
        var g = graph(parse("{\"a\": [], \"b\": {}, \"c\": 0}"));
        assertEquals(3, g.sinks().size());
        assertEquals(List.of(Basic.of(0)), leafValues(g));
        assertInstanceOf(JsonNode.ArrayNode.class, at(g, new Member("a")).orElseThrow());
        assertInstanceOf(JsonNode.ObjectNode.class, at(g, new Member("b")).orElseThrow());
    }

    @Test
    void navigateDownAndUp() {
        var g = graph(PROJECT);
        var junit = at(g, new Member("deps"), new Index(1)).orElseThrow();
        assertEquals(parse("{\"name\": \"junit\", \"version\": 6}"), junit.value());
        assertEquals(Optional.empty(), at(g, new Member("deps"), new Index(2)));

        var version = at(g, new Member("deps"), new Index(1), new Member("version")).orElseThrow();
        var parent = g.predecessorsOf(version).iterator().next();
        assertEquals(new Member("version"), parent.label());
        assertSame(junit, parent.from());
        assertEquals(List.of(new Member("deps"), new Index(1), new Member("version")), stepsTo(g, version));
        assertTrue(g.predecessorsOf(root(g)).isEmpty());
    }

    @Test
    void elementsKeepTheirOrder() {
        var g = graph(parse("[\"c\", \"a\", \"b\"]"));
        var out = g.successorsOf(root(g));
        assertEquals(List.of(new Index(0), new Index(1), new Index(2)), out.stream().map(Edge::label).toList());
        assertEquals(List.of(new JsonString("c"), new JsonString("a"), new JsonString("b")),
                out.stream().map(e -> e.to().value()).toList());
    }

    @Test
    void theGraphCanBeExtended() {
        // e.g. a reference from one position to another, then an immutable snapshot
        var g = graph(PROJECT);
        var basix = at(g, new Member("deps"), new Index(0)).orElseThrow();
        var junit = at(g, new Member("deps"), new Index(1)).orElseThrow();
        var snapshot = g.link(junit, basix, new Member("$ref")).immutable();
        assertEquals(10, snapshot.edgeCount());
        assertEquals(1, snapshot.sources().size());
    }

    @Test
    void graphsCompareByIdentity() {
        // the price of identity: equal documents give unequal graphs
        assertNotEquals(graph(PROJECT), graph(PROJECT));
    }

    @Test
    void traversalWithoutAGraph() {
        // for comparison: JsonValues compare by value, so only a tree traversal visits both 1s
        var walk = Traversal.ofTree((JsonValue v) -> v.children().toList());
        assertEquals(10, walk.depthFirstPreOrder(PROJECT).count());
        assertEquals(2, walk.breadthFirst(PROJECT).filter(Basic.of(1)::equals).count());
        assertEquals(9, Traversal.of((JsonValue v) -> v.children().toList()).breadthFirst(PROJECT).count());
    }

    // another "parser": plain Java maps and lists

    @Test
    void plainJavaCollections() {
        Object doc = Map.of("tags", List.of("a", "b", "a"), "size", 3);
        var g = JsonTree.of(doc,
                o -> o instanceof List<?> l ? l : null,
                o -> o instanceof Map<?, ?> m
                        ? m.entrySet().stream().map(e -> Map.entry(e.getKey().toString(), e.getValue())).toList()
                        : null);
        assertEquals(6, g.size());
        assertEquals(2, leafValues(g).stream().filter("a"::equals).count());
        assertEquals("b", at(g, new Member("tags"), new Index(1)).orElseThrow().value());
    }

    @Test
    void deepNestingDoesNotOverflow() {
        // an array nested 100 000 levels deep, given as numbers: n's only element is n + 1
        int depth = 100_000;
        var g = JsonTree.of(0, n -> n < depth ? List.of(n + 1) : null, _ -> null);
        assertEquals(depth + 1, g.size());
        var deepest = g.sinks().iterator().next();
        assertEquals(depth, deepest.value());
        assertEquals(depth, stepsTo(g, deepest).size());
    }

    @Test
    void functionsAreCalledOncePerValue() {
        var calls = new ArrayList<JsonValue>();
        JsonTree.of(PROJECT,
                v -> {
                    calls.add(v);
                    return v instanceof JsonArray(List<JsonValue> elements) ? elements : null;
                },
                v -> v instanceof JsonObject(Map<String, JsonValue> members) ? members.entrySet() : null);
        assertEquals(10, calls.size());
    }
}
