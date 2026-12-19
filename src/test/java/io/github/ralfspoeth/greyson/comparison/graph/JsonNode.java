package io.github.ralfspoeth.greyson.comparison.graph;

import static java.util.Objects.requireNonNull;

/**
 * A node of a graph made by {@link JsonTree}, i.e. a position in a document:
 * an object, an array or a leaf, holding the parser's own node found there.
 *
 * <p>
 * Nodes are compared by identity, not by their values: equal values at
 * different positions in a document are different nodes. (The node types of
 * JSON parsers usually compare by value, which would merge them.)
 * </p>
 *
 * @param <J> the parser's node type
 */
public sealed interface JsonNode<J> {

    /**
     * @return the parser's node at this position
     */
    J value();

    /**
     * An object; its members are the edges leaving it, labeled {@link Step.Member}.
     *
     * @param <J> the parser's node type
     */
    final class ObjectNode<J> implements JsonNode<J> {
        private final J value;

        ObjectNode(J value) {
            this.value = requireNonNull(value);
        }

        @Override
        public J value() {
            return value;
        }

        @Override
        public String toString() {
            return "{...}";
        }
    }

    /**
     * An array; its elements are the edges leaving it, labeled {@link Step.Index}.
     *
     * @param <J> the parser's node type
     */
    final class ArrayNode<J> implements JsonNode<J> {
        private final J value;

        ArrayNode(J value) {
            this.value = requireNonNull(value);
        }

        @Override
        public J value() {
            return value;
        }

        @Override
        public String toString() {
            return "[...]";
        }
    }

    /**
     * Anything that is neither an object nor an array: a string, number,
     * boolean or null, as the parser represents it.
     *
     * @param <J> the parser's node type
     */
    final class Leaf<J> implements JsonNode<J> {
        private final J value;

        Leaf(J value) {
            this.value = requireNonNull(value);
        }

        @Override
        public J value() {
            return value;
        }

        @Override
        public String toString() {
            return String.valueOf(value);
        }
    }
}
