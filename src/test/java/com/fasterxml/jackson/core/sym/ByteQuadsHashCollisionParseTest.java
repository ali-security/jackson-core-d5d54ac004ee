package com.fasterxml.jackson.core.sym;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that documents with property names crafted to collide in
 * {@link ByteQuadsCanonicalizer} regardless of hash seed (with earlier
 * hash functions) can be parsed: such names would fill up the spill-over
 * area and make parsing fail (or slow down lookups) for every seed.
 * [core#1840], [core#1936], [core#1938]
 */
class ByteQuadsHashCollisionParseTest
    extends JUnit5TestBase
{
    // Second quad of 2-quad (8-byte) names used to be added linearly, before
    // seed was mixed in: names with same such sum collided for every seed
    @Test
    void seedIndependentTwoQuadCollisionsParse() throws Exception
    {
        final List<String> names = _linearTwoQuadCollidingNames(1000);
        for (String name : names) {
            assertEquals(2, calcQuads(name).length);
        }
        _verifyParseAndSpread(names);
    }

    // Quads past first 3 of long names used to be summed (order-independently):
    // names that only differ by order of those quads collided for every seed
    @Test
    void permutedTailQuadNamesParse() throws Exception
    {
        final List<String> names = new ArrayList<>();
        _permute(new ArrayList<>(Arrays.asList("aaaa", "bbbb", "cccc", "dddd", "eeee", "ffff")),
                0, "x0__________", names);
        _verifyParseAndSpread(names.subList(0, 700));
    }

    private void _verifyParseAndSpread(List<String> names) throws Exception
    {
        final byte[] doc = _doc(names);
        for (int mode : ALL_BINARY_MODES) {
            // FAIL_ON_SYMBOL_HASH_OVERFLOW enabled by default: would fail if names collided
            try (JsonParser p = createParser(new JsonFactory(), mode, doc)) {
                int count = 0;
                JsonToken t;
                while ((t = p.nextToken()) != null) {
                    if (t == JsonToken.FIELD_NAME) {
                        ++count;
                    }
                }
                assertEquals(names.size(), count);
            }
        }
        // and names must be spread across buckets for any seed
        for (int seed : new int[] { 1, 137, 33333, 987654321 }) {
            final ByteQuadsCanonicalizer symbols = ByteQuadsCanonicalizer.createRoot(seed)
                    .makeChild(JsonFactory.Feature.collectDefaults());
            final Set<Integer> hashes = new HashSet<>();
            for (String name : names) {
                int[] q = calcQuads(name);
                hashes.add((q.length == 2) ? symbols.calcHash(q[0], q[1])
                        : symbols.calcHash(q, q.length));
                symbols.addName(name, q, q.length);
            }
            assertTrue(hashes.size() > names.size() - 3,
                    "Only "+hashes.size()+" distinct hashes for "+names.size()+" names, seed "+seed);
            assertTrue(symbols.spilloverCount() < 16,
                    "Spill-over count "+symbols.spilloverCount()+" for "+names.size()
                    +" names, seed "+seed);
        }
    }

    // Generates 8-byte ASCII names for which first quad (shuffled) plus 33 times
    // second quad is the same value
    private List<String> _linearTwoQuadCollidingNames(int count)
    {
        // modular (2^32) inverse of 33, via Newton's method
        int inv33 = 33;
        for (int i = 0; i < 5; ++i) {
            inv33 *= 2 - 33 * inv33;
        }
        final int[] base = calcQuads("abcdefgh");
        final int target = _linearTwoQuadSum(base[0], base[1]);
        final List<String> result = new ArrayList<>();
        // all 4-character base-36 values
        for (int i = 36 * 36 * 36; result.size() < count; ++i) {
            final String first = Integer.toString(i, 36);
            final int q1 = calcQuads(first)[0];
            final int q2 = (target - _linearTwoQuadSum(q1, 0)) * inv33;
            final StringBuilder sb = new StringBuilder(first);
            for (int shift = 24; shift >= 0; shift -= 8) {
                int b = (q2 >>> shift) & 0xFF;
                if (b < '#' || b > '~' || b == '\\') {
                    break;
                }
                sb.append((char) b);
            }
            if (sb.length() == 8) {
                result.add(sb.toString());
            }
        }
        return result;
    }

    private static int _linearTwoQuadSum(int q1, int q2)
    {
        int hash = q1;
        hash += (hash >>> 15);
        hash ^= (hash >>> 9);
        return hash + (q2 * 33);
    }

    private static void _permute(List<String> quads, int index, String prefix, List<String> result)
    {
        if (index == quads.size()) {
            StringBuilder sb = new StringBuilder(prefix);
            for (String quad : quads) {
                sb.append(quad);
            }
            result.add(sb.toString());
            return;
        }
        for (int i = index; i < quads.size(); ++i) {
            Collections.swap(quads, index, i);
            _permute(quads, index + 1, prefix, result);
            Collections.swap(quads, index, i);
        }
    }

    private byte[] _doc(List<String> names)
    {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < names.size(); ++i) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(names.get(i)).append("\":0");
        }
        return utf8Bytes(sb.append('}').toString());
    }
}
