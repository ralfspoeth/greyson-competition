package io.github.ralfspoeth.greyson.comparison.graph;

import io.github.ralfspoeth.graph.Graph;
import io.github.ralfspoeth.graph.MutableGraph;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static java.util.Objects.requireNonNull;

/**
 * Converts the document of any JSON parser into a graph.
 *
 * <p>
 * The graph has one {@link JsonNode} per position in the document and an edge
 * from each object or array to each of its children, labeled with a {@link Step}:
 * the member name or the index. Nodes are compared by identity, so equal values
 * at different positions stay apart. Each node holds the parser's own node, so
 * the parser's API remains at hand.
 * </p>
 *
 * <p>
 * {@link #of(Object, Function, Function)} needs to know only how to get the
 * elements of an array and the members of an object, e.g.:
 * </p>
 * <table>
 * <caption>Successor functions for some parsers</caption>
 * <tr><th>Parser</th><th>{@code J}</th><th>{@code elements}</th><th>{@code members}</th></tr>
 * <tr><td>Greyson</td><td>{@code JsonValue}</td>
 * <td>{@code v -> v instanceof JsonArray a ? a.elements() : null}</td>
 * <td>{@code v -> v instanceof JsonObject o ? o.members().entrySet() : null}</td></tr>
 * <tr><td>Jackson 2.15+ (and 3)</td><td>{@code JsonNode}</td>
 * <td>{@code n -> n.isArray() ? n : null}</td>
 * <td>{@code n -> n.isObject() ? n.properties() : null}</td></tr>
 * <tr><td>Gson</td><td>{@code JsonElement}</td>
 * <td>{@code e -> e.isJsonArray() ? e.getAsJsonArray() : null}</td>
 * <td>{@code e -> e.isJsonObject() ? e.getAsJsonObject().entrySet() : null}</td></tr>
 * <tr><td>Jakarta JSON-P</td><td>{@code JsonValue}</td>
 * <td>{@code v -> v instanceof JsonArray a ? a : null}</td>
 * <td>{@code v -> v instanceof JsonObject o ? o.entrySet() : null}</td></tr>
 * </table>
 * <p>
 * {@code JsonTreeTest} runs the Greyson, Jackson 2 and Gson rows; the JSON-P row is untested.
 * </p>
 *
 * <p>
 * Members and elements keep the order the parser gives them:
 * {@code successorsOf(node)} lists them in that order.
 * </p>
 *
 * <p>
 * The graph is all there is; it answers the usual questions about a document:
 * </p>
 * {@snippet :
 * MutableGraph<JsonNode<JsonValue>, Step> g = JsonTree.of(json, elements, members);
 * JsonNode<JsonValue> root = g.source().orElseThrow();                // the only source
 * g.predecessorsOf(node);                                              // the parent, and the step from it
 * g.shortestPath(root, node).orElseThrow().labels();                   // the steps from the root
 * g.sinks().stream().filter(n -> n instanceof JsonNode.Leaf<JsonValue>); // the leaves
 * }
 *
 * <p>
 * The graph is mutable so that it can be extended, e.g. by edges for references
 * within the document, before taking an immutable snapshot with
 * {@link MutableGraph#immutable()}.
 * </p>
 */
public final class JsonTree {

    private JsonTree() {}

    /**
     * Converts a document of any JSON parser into a directed tree whose only
     * source is the node of {@code root}.
     * A value for which {@code elements} returns non-{@code null} is an array;
     * otherwise, one for which {@code members} returns non-{@code null} is an object;
     * otherwise it is a leaf. Each function is called at most once per value.
     * The graph is grown with {@link MutableGraph#unfold}, breadth-first and without
     * recursion, so deep nesting is fine.
     *
     * @param root     the document
     * @param elements the elements of an array; {@code null} for anything else
     * @param members  the members of an object, name to value; {@code null} for anything else
     * @param <J>      the parser's node type
     * @return a new graph of the document
     */
    public static <J> MutableGraph<JsonNode<J>, Step> of(
            J root,
            Function<? super J, ? extends @Nullable Iterable<? extends J>> elements,
            Function<? super J, ? extends @Nullable Iterable<? extends Map.Entry<String, ? extends J>>> members) {
        var unfolder = new Unfolder<>(requireNonNull(elements), requireNonNull(members));
        return Graph.<JsonNode<J>, Step>directed()
                .unfold(List.of(unfolder.node(root)), unfolder::children);
    }

    /**
     * Wraps values into nodes, remembering the children obtained while
     * classifying a value until {@link MutableGraph#unfold} asks for them,
     * so that each function is called at most once per value.
     */
    private static final class Unfolder<J> {
        private final Function<? super J, ? extends @Nullable Iterable<? extends J>> elements;
        private final Function<? super J, ? extends @Nullable Iterable<? extends Map.Entry<String, ? extends J>>> members;
        private final Map<JsonNode<J>, Iterable<?>> pending = new IdentityHashMap<>();

        Unfolder(Function<? super J, ? extends @Nullable Iterable<? extends J>> elements,
                 Function<? super J, ? extends @Nullable Iterable<? extends Map.Entry<String, ? extends J>>> members) {
            this.elements = elements;
            this.members = members;
        }

        /** the node of a value, an array if it has elements, else an object if it has members, else a leaf */
        JsonNode<J> node(J value) {
            requireNonNull(value, "JSON value");
            var el = elements.apply(value);
            if (el != null) {
                var node = new JsonNode.ArrayNode<>(value);
                pending.put(node, el);
                return node;
            }
            var mem = members.apply(value);
            if (mem != null) {
                var node = new JsonNode.ObjectNode<>(value);
                pending.put(node, mem);
                return node;
            }
            return new JsonNode.Leaf<>(value);
        }

        /** the children of a node, each with the step leading there */
        @SuppressWarnings("unchecked")
        List<Map.Entry<Step, JsonNode<J>>> children(JsonNode<J> node) {
            var raw = pending.remove(node);
            var result = new ArrayList<Map.Entry<Step, JsonNode<J>>>();
            switch (node) {
                case JsonNode.ArrayNode<J> _ -> {
                    int i = 0;
                    for (J element : (Iterable<? extends J>) requireNonNull(raw)) {
                        result.add(Map.entry(new Step.Index(i++), node(element)));
                    }
                }
                case JsonNode.ObjectNode<J> _ -> {
                    for (var member : (Iterable<? extends Map.Entry<String, ? extends J>>) requireNonNull(raw)) {
                        var name = requireNonNull(member.getKey(), "member name");
                        result.add(Map.entry(new Step.Member(name), node(member.getValue())));
                    }
                }
                case JsonNode.Leaf<J> _ -> {}
            }
            return result;
        }
    }
}
