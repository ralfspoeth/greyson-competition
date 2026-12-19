package io.github.ralfspoeth.greyson.comparison.graph;

/**
 * The label of an edge in a graph made by {@link JsonTree}: the step from an object or array
 * to one of its children.
 */
public sealed interface Step {

    /**
     * The step to the member of an object.
     *
     * @param name the member name
     */
    record Member(String name) implements Step {}

    /**
     * The step to the element of an array.
     *
     * @param i the index, from 0
     */
    record Index(int i) implements Step {}
}
