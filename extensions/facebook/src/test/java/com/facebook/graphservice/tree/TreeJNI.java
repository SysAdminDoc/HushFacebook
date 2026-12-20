/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.graphservice.tree;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A test stand-in for Facebook's JNI tree, the base of every model. The GenAI feed rule reads its
 * public {@code mTypeTag} by reflection, and the GenAI reel rule reads a reel attribution's flag
 * through the public readers Facebook keeps on it: {@code getBooleanValue(int)}, keyed by the hash
 * of the field's GraphQL name, {@code hasFieldValue(int)} and {@code getTypeName()}. Like
 * Facebook's, a boolean the tree doesn't hold reads false. Every boolean read is counted, so a
 * test can show that a switched-off rule reads nothing.
 *
 * <p>The file name reads a post's owner, actors, name and creation time through the kept
 * {@code getTree}, {@code getTreeList}, {@code getString} and {@code getTimeValue}, by the same
 * hashes, after asking {@code isValidGraphServicesJNIModel}. Like Facebook's, a field the tree
 * doesn't hold reads as null, an empty list or 0. A photo's image sizes read through the kept
 * {@code getIntValue}, the same way.
 *
 * <p>Hide posts from groups you're not in reads a group a story's title names as a profile through
 * the kept {@code reinterpret(Class, int)}.
 */
public class TreeJNI {
    public final int mTypeTag;
    private final Map<Integer, Boolean> booleans = new HashMap<>();
    private final Map<Integer, String> strings = new HashMap<>();
    private final Map<Integer, TreeJNI> trees = new HashMap<>();
    private final Map<Integer, List<? extends TreeJNI>> lists = new HashMap<>();
    private final Map<Integer, Long> times = new HashMap<>();
    private final Map<Integer, Integer> numbers = new HashMap<>();
    private final String typeName;
    private boolean valid = true;
    public int booleanReads;
    public int treeReads;
    public int debugReads;
    private String debug;

    /**
     * Whether one of the file name's readers asked the tree after it was released. On a phone that
     * read goes to native code with nothing behind it, which no try block catches, so a test asks
     * this flag rather than waiting for an exception.
     */
    public boolean readAfterRelease;

    /** A tree with no type tag and no type name, as the file name's reads see one. */
    public TreeJNI() {
        this(0, null);
    }

    public TreeJNI(int typeTag) {
        this(typeTag, null);
    }

    /** A tree answering {@code typeName}, as a Pando attribution does. */
    public TreeJNI(String typeName) {
        this(0, typeName);
    }

    private TreeJNI(int typeTag, String typeName) {
        this.mTypeTag = typeTag;
        this.typeName = typeName;
    }

    /** Sets the boolean field named {@code field}, the way a fetched tree holds it. */
    public TreeJNI holding(String field, boolean value) {
        return holding(field.hashCode(), value);
    }

    /** Sets a boolean by id when Facebook's client doesn't spell out the GraphQL field name. */
    public TreeJNI holding(int field, boolean value) {
        booleans.put(field, value);
        return this;
    }

    /** Sets the string field named {@code field}. */
    public TreeJNI with(String field, String value) {
        strings.put(field.hashCode(), value);
        return this;
    }

    /** Sets the model field named {@code field}. */
    public TreeJNI with(String field, TreeJNI value) {
        trees.put(field.hashCode(), value);
        return this;
    }

    /** Sets the model field with GraphQL id {@code field}, for one whose name the client never spells. */
    public TreeJNI with(int field, TreeJNI value) {
        trees.put(field, value);
        return this;
    }

    /** Sets the model list field named {@code field}. */
    public TreeJNI with(String field, List<? extends TreeJNI> value) {
        lists.put(field.hashCode(), value);
        return this;
    }

    /** Sets the time field named {@code field}, in seconds, as GraphQL carries a creation_time. */
    public TreeJNI with(String field, long seconds) {
        times.put(field.hashCode(), seconds);
        return this;
    }

    /** Sets the int field named {@code field}, as an image holds its width and height. */
    public TreeJNI number(String field, int value) {
        numbers.put(field.hashCode(), value);
        return this;
    }

    /** Sets what {@link #toExpensiveHumanReadableDebugString} answers, as a Bloks-drawn card spells itself out. */
    public TreeJNI debugString(String value) {
        debug = value;
        return this;
    }

    /** Facebook's is abstract here and native on Pando's tree, so it's counted as a native read. */
    public String toExpensiveHumanReadableDebugString() {
        nativeRead();
        debugReads++;
        return debug;
    }

    /** A tree whose native side is gone, as after Facebook releases it. */
    public TreeJNI releasedTree() {
        valid = false;
        return this;
    }

    public final boolean getBooleanValue(int key) {
        booleanReads++;
        Boolean value = booleans.get(key);
        return value != null && value;
    }

    public final boolean hasFieldValue(int key) {
        return booleans.containsKey(key) || numbers.containsKey(key);
    }

    public boolean isValidGraphServicesJNIModel() {
        return valid;
    }

    public String getTypeName() {
        return typeName;
    }

    public final String getString(int field) {
        nativeRead();
        return strings.get(field);
    }

    /**
     * Facebook's returns its Tree interface; the object behind it is a tree like this one. Every
     * read is counted, so a test can show a switched-off rule asks no tree. Facebook's is final;
     * this one isn't, so a test tree can make the read fail.
     */
    public TreeJNI getTree(int field) {
        treeReads++;
        nativeRead();
        return trees.get(field);
    }

    /** Facebook's returns an ImmutableList, which is a List; an unset field is an empty one. */
    public final List<? extends TreeJNI> getTreeList(int field) {
        nativeRead();
        List<? extends TreeJNI> list = lists.get(field);
        return list == null ? Collections.<TreeJNI>emptyList() : list;
    }

    public final long getTimeValue(int field) {
        nativeRead();
        Long seconds = times.get(field);
        return seconds == null ? 0 : seconds;
    }

    public final int getIntValue(int field) {
        nativeRead();
        Integer value = numbers.get(field);
        return value == null ? 0 : value;
    }

    /** What {@link #reinterpret} answers, set by a test. */
    public TreeJNI reinterpreted;
    /** How many times {@link #reinterpret} was called, and what the last call asked for. */
    public int reinterprets;
    public Class<?> reinterpretedAs;
    public int reinterpretedTag;

    /**
     * Facebook's is public and native: the same tree read as another model class under another type
     * tag, the call its TreeConverter makes. This one answers {@link #reinterpreted} and records the
     * call, counted as a native read.
     */
    public TreeJNI reinterpret(Class<?> modelClass, int typeTag) {
        nativeRead();
        reinterprets++;
        reinterpretedAs = modelClass;
        reinterpretedTag = typeTag;
        return reinterpreted;
    }

    /** The string field [field] as a model's own cache would answer it, with no native read. */
    protected final String cachedString(int field) {
        return strings.get(field);
    }

    private void nativeRead() {
        if (!valid) readAfterRelease = true;
    }
}
