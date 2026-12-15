package com.theolincke.jlocalstorage.bytesdb;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.theolincke.jlocalstorage.bytesdb.BytesDB;
import com.theolincke.jlocalstorage.bytesdb.BytesDBException;
import com.theolincke.jlocalstorage.bytesdb.BytesDBTransaction;
import com.theolincke.jlocalstorage.bytesdb.Variable;
import com.theolincke.jlocalstorage.bytesdb.AppExecutors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class BytesDBTest {

    @TempDir
    Path tempDir;

    private BytesDB db;

    @BeforeEach
    void setUp() throws Exception {
        db = new BytesDB(tempDir.resolve("db"));
    }

    // Helpers

    private static byte[] u8s(int... vals) {
        byte[] buf = new byte[vals.length];
        for (int i = 0; i < vals.length; i++) {
            buf[i] = (byte) vals[i];
        }
        return buf;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writeGreenPathCases")
    void write_greenPath(String name, byte[] initial, ThrowingConsumer<BytesDBTransaction> mutation, byte[] expected)
        throws Exception {

        // 1. setup tx commits initial data
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        if (initial.length > 0) {
            setup.append("foo", initial);
        }
        setup.commit();

        // 2. mutation tx applies the op
        BytesDBTransaction tx = db.beginTransaction();
        mutation.accept(tx);
        tx.commit();

        // 3. verify tx reads back and asserts the full expected array.
        BytesDBTransaction verify = db.beginTransaction();
        long len = verify.get("foo").length();
        assertArrayEquals(expected, verify.read("foo", 0, len));
        verify.commit();
    }

    static Stream<Arguments> writeGreenPathCases() {
        return Stream.of(
            Arguments.of(
                "append elements at end",
                new byte[] {},
                (ThrowingConsumer<BytesDBTransaction>) tx -> {
                    tx.append("foo", u8s(1, 2, 3));
                    tx.append("foo", u8s(4, 5));
                },
                new byte[] {1, 2, 3, 4, 5}),
            Arguments.of(
                "prepend elements at start",
                new byte[] {3, 4, 5},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.prepend("foo", u8s(1, 2)),
                new byte[] {1, 2, 3, 4, 5}),
            Arguments.of(
                "prepend into empty",
                new byte[] {},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.prepend("foo", u8s(7, 8)),
                new byte[] {7, 8}),
            Arguments.of(
                "insert at start",
                new byte[] {2, 3, 4},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.insert("foo", 0, u8s(1)),
                new byte[] {1, 2, 3, 4}),
            Arguments.of(
                "insert at end",
                new byte[] {1, 2, 3},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.insert("foo", 3, u8s(4)),
                new byte[] {1, 2, 3, 4}),
            Arguments.of(
                "insert in middle",
                new byte[] {1, 3, 4},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.insert("foo", 1, u8s(2)),
                new byte[] {1, 2, 3, 4}),
            Arguments.of(
                "insert multiple elements at once",
                new byte[] {1, 5},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.insert("foo", 1, u8s(2, 3, 4)),
                new byte[] {1, 2, 3, 4, 5}),
            Arguments.of(
                "write overwrites range",
                new byte[] {1, 2, 3, 4, 5},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.write("foo", 1, u8s(20, 30)),
                new byte[] {1, 20, 30, 4, 5}),
            Arguments.of(
                "write single element",
                new byte[] {0, 0, 0},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.write("foo", 1, u8s(42)),
                new byte[] {0, 42, 0}),
            Arguments.of(
                "remove contiguous range",
                new byte[] {1, 2, 3, 4, 5},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.remove("foo", 1, 3),
                new byte[] {1, 5}),
            Arguments.of(
                "remove all elements",
                new byte[] {1, 2, 3},
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.remove("foo", 0, 3),
                new byte[] {}),
            Arguments.of(
                "append and prepend alternating",
                new byte[] {},
                (ThrowingConsumer<BytesDBTransaction>) tx -> {
                    tx.append("foo", u8s(3));
                    tx.prepend("foo", u8s(2));
                    tx.append("foo", u8s(4));
                    tx.prepend("foo", u8s(1));
                },
                new byte[] {1, 2, 3, 4}),
            Arguments.of(
                "remove then insert",
                new byte[] {1, 2, 3, 4, 5},
                (ThrowingConsumer<BytesDBTransaction>) tx -> {
                    tx.remove("foo", 2, 1);
                    tx.insert("foo", 2, u8s(99));
                },
                new byte[] {1, 2, 99, 4, 5}),
            Arguments.of(
                "remove all then append restores content",
                new byte[] {1, 2, 3},
                (ThrowingConsumer<BytesDBTransaction>) tx -> {
                    tx.remove("foo", 0, 3);
                    tx.append("foo", u8s(4, 5, 6));
                },
                new byte[] {4, 5, 6})
        );
    }

    // create / get / delete

    @Test
    void create_newVariable_succeeds() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.commit();

        tx = db.beginTransaction();
        Variable v = tx.get("foo");
        tx.commit();

        assertEquals("foo", v.name());
        assertEquals(0, v.length());
    }

    @Test
    void createOrElseReset_duplicate_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        assertThrows(BytesDBException.class, () -> tx.create("foo"));
    }

    @Test
    void get_missing_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        assertThrows(BytesDBException.class, () -> tx.get("nope"));
    }

    @Test
    void delete_removes_variable() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.commit();

        tx = db.beginTransaction();
        tx.delete("foo");
        tx.commit();

        final BytesDBTransaction _tx = db.beginTransaction();
        assertThrows(BytesDBException.class, () -> _tx.get("foo"));
    }

    @Test
    void delete_missing_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        assertThrows(IOException.class, () -> tx.delete("nope"));
    }

    // append

    @Test
    void append_updatesLength() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(10, 20, 30));
        assertEquals(3, tx.get("foo").length());
        tx.commit();
    }

    @ParameterizedTest(name = "append {0} u32 elements")
    @ValueSource(ints = {1, 2, 5, 10, 100, 1000})
    void append_variousCounts_lengthCorrect(int count) throws Exception {
        byte[] data = new byte[count];
        for (int i = 0; i < count; i++) {
            data[i] = (byte) i;
        }
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", data);
        assertEquals(count, tx.get("foo").length());
        assertArrayEquals(data, tx.read("foo", 0, count));
        tx.commit();
    }

    // insert

    @Test
    void insert_outOfBounds_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2));
        assertThrows(BytesDBException.class, () -> tx.insert("foo", 5, u8s(99)));
    }

    @ParameterizedTest(name = "insert at position {0} in [1,2,3,4]")
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void insert_atEveryPosition_lengthIncreases(int pos) throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3, 4));
        tx.insert("foo", pos, u8s(99));
        assertEquals(5, tx.get("foo").length());
        assertEquals(99, tx.read("foo", pos, 1)[0]);
        tx.commit();
    }

    @ParameterizedTest(name = "insert at bad offset {0} throws")
    @ValueSource(ints = {5, 6, 100, Integer.MAX_VALUE})
    void insert_outOfBounds_throws_parameterized(int badOffset) throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3, 4));
        assertThrows(BytesDBException.class, () -> tx.insert("foo", badOffset, u8s(99)));
    }

    // read

    @Test
    void appendThenRead_emptyAfterCreate() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        assertEquals(0, tx.read("foo", 0, 0).length);
        tx.commit();
    }

    // write

    @Test
    void write_doesNotChangeLength() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3));
        tx.write("foo", 0, u8s(10, 20, 30));
        assertEquals(3, tx.get("foo").length());
        tx.commit();
    }

    // remove

    @Test
    void remove_updatesLength() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3, 4, 5));
        tx.remove("foo", 0, 2);
        assertEquals(3, tx.get("foo").length());
        tx.commit();
    }

    @Test
    void remove_outOfBoundsIndices_skippedSilently() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3));
        tx.remove("foo", 2, 5); // indices 2..6, only 2 valid
        assertArrayEquals(new byte[] {1, 2}, tx.read("foo", 0, 2));
        tx.commit();
    }

    @ParameterizedTest(name = "remove first {0} elements")
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void remove_firstN_lengthCorrect(int n) throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3, 4, 5));
        tx.remove("foo", 0, n);
        assertEquals(5 - n, tx.get("foo").length());
        tx.commit();
    }

    @Test
    void test_rollback_revertsChanges() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3));
        tx.commit();

        // All of these are the same

        BytesDBTransaction tx2 = db.beginTransaction();
        tx2.append("foo", u8s(99));
        tx2.rollback();
        assertThrows(BytesDBException.class, () -> tx2.append("foo", u8s(99)));

        BytesDBTransaction tx3 = db.beginTransaction();
        try {
            tx3.append("foo", u8s(99));
            throw new Exception("FAIL");
        } catch (Exception ignored) {
            tx3.rollback();
        }

        BytesDBTransaction tx4 = db.beginTransaction();
        assertEquals(3, tx4.get("foo").length());
        assertArrayEquals(new byte[] {1, 2, 3}, tx4.read("foo", 0, 3));
        tx4.commit();
    }

    @RepeatedTest(10)
    void test_commitIsSerializable() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(1, 2, 3));
        setup.commit();

        CountDownLatch sync = new CountDownLatch(2);

        AtomicInteger firstToExecute = new AtomicInteger(-1);

        Future<?> first = AppExecutors.IO.submit(() -> {
            sync.countDown();
            try {
                sync.await();
            } catch (InterruptedException e) {
                fail();
            }

            try {
                BytesDBTransaction tx = db.beginTransaction();
                firstToExecute.compareAndExchange(-1, 0);
                tx.append("foo", u8s(4, 5, 6));
                tx.commit();
            } catch (Exception e) {
                fail();
            }
        });

        Future<?> second = AppExecutors.IO.submit(() -> {
            sync.countDown();
            try {
                sync.await();
            } catch (InterruptedException e) {
                fail();
            }

            try {
                BytesDBTransaction tx = db.beginTransaction();
                firstToExecute.compareAndExchange(-1, 1);
                tx.append("foo", u8s(7, 8, 9));
                tx.commit();
            } catch (Exception e) {
                fail();
            }
        });

        first.get();
        second.get();

        if (firstToExecute.get() == 0) {
            BytesDBTransaction verify = db.beginTransaction();
            assertEquals(9, verify.get("foo").length());
            assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9}, verify.read("foo", 0, 9));
            verify.commit();
        } else if (firstToExecute.get() == 1) {
            BytesDBTransaction verify = db.beginTransaction();
            assertEquals(9, verify.get("foo").length());
            assertArrayEquals(new byte[] {1, 2, 3, 7, 8, 9, 4, 5, 6}, verify.read("foo", 0, 9));
            verify.commit();
        } else {
            fail();
        }
    }

    @RepeatedTest(10)
    void test_rollbackIsSerializable() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(1, 2, 3));
        setup.commit();

        CountDownLatch sync = new CountDownLatch(2);

        Future<?> first = AppExecutors.IO.submit(() -> {
            sync.countDown();
            try {
                sync.await();
            } catch (InterruptedException e) {
                fail();
            }

            try {
                BytesDBTransaction tx = db.beginTransaction();
                tx.append("foo", u8s(4, 5, 6));
                tx.commit();
            } catch (Exception e) {
                fail();
            }
        });

        Future<?> second = AppExecutors.IO.submit(() -> {
            sync.countDown();
            try {
                sync.await();
            } catch (InterruptedException e) {
                fail();
            }

            try {
                BytesDBTransaction tx = db.beginTransaction();
                tx.append("foo", u8s(7, 8, 9));
                tx.rollback();
            } catch (Exception e) {
                fail();
            }
        });

        first.get();
        second.get();

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(6, verify.get("foo").length());
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6}, verify.read("foo", 0, 6));
        verify.commit();
    }

    @Test
    void operationAfterCommit_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.commit();
        assertThrows(BytesDBException.class, () -> tx.get("foo"));
    }

    @Test
    void operationAfterRollback_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.rollback();
        assertThrows(BytesDBException.class, () -> tx.get("foo"));
    }

    @Test
    void doubleCommit_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.commit();
        assertThrows(BytesDBException.class, tx::commit);
    }

    @ParameterizedTest(name = "rollback after {0}")
    @MethodSource("mutationOps")
    void rollback_revertsAllMutations(String opName, ThrowingConsumer<BytesDBTransaction> op) throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(1, 2, 3, 4, 5));
        setup.commit();

        BytesDBTransaction tx = db.beginTransaction();
        op.accept(tx);
        tx.rollback();

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(5, verify.get("foo").length());
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, verify.read("foo", 0, 5));
        verify.commit();
    }

    static Stream<Arguments> mutationOps() {
        return Stream.of(
            Arguments.of("append", (ThrowingConsumer<BytesDBTransaction>) tx -> tx.append("foo", u8s(99))),
            Arguments.of("prepend", (ThrowingConsumer<BytesDBTransaction>) tx -> tx.prepend("foo", u8s(0))),
            Arguments.of("insert middle", (ThrowingConsumer<BytesDBTransaction>) tx -> tx.insert("foo", 2, u8s(0))),
            Arguments.of(
                "write",
                (ThrowingConsumer<BytesDBTransaction>) tx -> tx.write("foo", 0, u8s(99, 99, 99, 99, 99))),
            Arguments.of("remove first", (ThrowingConsumer<BytesDBTransaction>) tx -> tx.remove("foo", 0, 1)),
            Arguments.of("remove all", (ThrowingConsumer<BytesDBTransaction>) tx -> tx.remove("foo", 0, 5))
        );
    }

    @FunctionalInterface
    interface ThrowingConsumer<T> {
        void accept(T t) throws Exception;
    }

    // recovery

    @Test
    void recovery_afterCrash_restoresOriginalState() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(1, 2, 3));
        setup.commit();

        BytesDBTransaction tx = db.beginTransaction();
        tx.append("foo", u8s(99, 100));
        db.recoverThenUnlock(); // simulate crash — skip commit

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(3, verify.get("foo").length());
        assertArrayEquals(new byte[] {1, 2, 3}, verify.read("foo", 0, 3));
        verify.commit();
    }

    @Test
    void recovery_withCommitMarker_doesNotReplayUndo() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(10, 20));
        setup.commit();

        Files.createFile(tempDir.resolve("db").resolve("commit"));
        db.recover();

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(2, verify.get("foo").length());
        verify.commit();
    }

    // Multi-variable / cross-transaction state

    @Test
    void multipleVariables_independentState() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("a");
        tx.createOrElseReset("b");
        tx.append("a", u8s(1, 2, 3));
        tx.append("b", u8s(10, 20));
        assertEquals(3, tx.get("a").length());
        assertEquals(2, tx.get("b").length());
        tx.commit();
    }

    @Test
    void multipleVariables_rollbackReverts_allOfThem() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("a");
        setup.createOrElseReset("b");
        setup.append("a", u8s(1, 2));
        setup.append("b", u8s(3, 4));
        setup.commit();

        BytesDBTransaction tx = db.beginTransaction();
        tx.append("a", u8s(99));
        tx.append("b", u8s(99));
        tx.rollback();

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(2, verify.get("a").length());
        assertEquals(2, verify.get("b").length());
        verify.commit();
    }

    @Test
    void sequentialTransactions_seeEachOthersCommits() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("counter");
        setup.append("counter", u8s(0));
        setup.commit();

        for (int val = 1; val <= 5; val++) {
            BytesDBTransaction tx = db.beginTransaction();
            tx.write("counter", 0, u8s(val));
            tx.commit();
        }

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(5, verify.read("counter", 0, 1)[0]);
        verify.commit();
    }

    // Large data

    @Test
    void largeAppend_roundTrips() throws Exception {
        int n = 10_000;
        byte[] data = new byte[n];
        for (int i = 0; i < n; i++) {
            data[i] = (byte) i;
        }
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("big");
        tx.append("big", data);
        assertEquals(n, tx.get("big").length());
        assertArrayEquals(data, tx.read("big", 0, n));
        tx.commit();
    }

    @Test
    void manyAppends_accumulateCorrectly() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        for (int i = 0; i < 100; i++) {
            tx.append("foo", u8s(i));
        }
        assertEquals(100, tx.get("foo").length());
        byte[] got = tx.read("foo", 0, 100);
        for (int i = 0; i < 100; i++) {
            assertEquals(i, got[i]);
        }
        tx.commit();
    }

    // Edge cases

    @Test
    void createOrElseReset_existingVar_resetsToEmpty() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.append("foo", u8s(1, 2, 3));
        setup.commit();

        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo"); // should reset, not throw
        assertEquals(0, tx.get("foo").length());
        tx.commit();
    }

    @Test
    void delete_thenRecreate_works() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.append("foo", u8s(1, 2, 3));
        tx.delete("foo");
        tx.createOrElseReset("foo");
        assertEquals(0, tx.get("foo").length());
        tx.commit();
    }

    @Test
    void get_afterDelete_inSameTransaction_throws() throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset("foo");
        tx.delete("foo");
        assertThrows(BytesDBException.class, () -> tx.get("foo"));
        tx.rollback();
    }

    @ParameterizedTest(name = "delete then get \"{0}\" throws")
    @ValueSource(strings = {"foo", "bar", "baz"})
    void delete_thenGet_throws(String name) throws Exception {
        BytesDBTransaction tx = db.beginTransaction();
        tx.createOrElseReset(name);
        tx.delete(name);
        assertThrows(BytesDBException.class, () -> tx.get(name));
        tx.rollback();
    }

    @Test
    void multipleCommits_accumulateState() throws Exception {
        BytesDBTransaction setup = db.beginTransaction();
        setup.createOrElseReset("foo");
        setup.commit();

        for (int i = 0; i < 10; i++) {
            BytesDBTransaction tx = db.beginTransaction();
            tx.append("foo", u8s(i));
            tx.commit();
        }

        BytesDBTransaction verify = db.beginTransaction();
        assertEquals(10, verify.get("foo").length());
        byte[] got = verify.read("foo", 0, 10);
        for (int i = 0; i < 10; i++) {
            assertEquals(i, got[i]);
        }
        verify.commit();
    }
}