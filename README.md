jlocalstorage
=============

Key-value storage for byte arrays. The default implementation is BytesDB,
a small file database with serializable transactions and crash recovery.
No runtime dependencies. Java 21+.

## Dependency

Published to Maven Central.

```groovy
repositories {
    mavenCentral()
}

dependencies {
    implementation 'com.theolincke:jlocalstorage:0.1.0'
}
```

## Usage

```java
import com.theolincke.jlocalstorage.LocalStorage;

LocalStorage storage = LocalStorage.of(Path.of(System.getProperty("user.home"), ".myapp"));

storage.save("token", "abc".getBytes());
Optional<byte[]> token = storage.get("token");   // Optional[abc]
boolean existed = storage.remove("token");        // true
```

- `of` creates the folder if it does not exist. Its parent must exist.
- `of` runs crash recovery before it returns.
- Each call is one transaction.
- Open one `LocalStorage` per folder. The transaction lock belongs to one
  instance, so two instances on the same folder do not block each other.

For tests, use `new InMemoryLocalStorage()`.

## BytesDB

Use BytesDB directly for more than one operation per transaction, or for
partial reads and writes:

```java
import com.theolincke.jlocalstorage.bytesdb.*;

BytesDB db = new BytesDB(folder);
try (BytesDBTransaction tx = db.beginTransaction()) {
    tx.createOrOverride("log", "hello".getBytes());
    tx.append("log", " world".getBytes());
    byte[] part = tx.read("log", 0, 5);           // "hello"
    tx.commit();
}
```

Other operations: `create`, `exists`, `get`, `getAll`, `delete`, `prepend`,
`insert`, `write`, `remove`, `rollback`. Only one transaction runs at a time.
Other threads block in `beginTransaction()`.

`close()` **commits** a transaction that is not done yet. To discard
changes, call `rollback()` explicitly.

## License

Apache License 2.0. See [LICENSE](LICENSE).
