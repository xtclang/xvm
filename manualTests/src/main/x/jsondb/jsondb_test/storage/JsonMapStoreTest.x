import collections.ArrayOrderedSet;

import jsondb.Catalog;
import jsondb.storage.ObjectStore;
import jsondb.storage.JsonMapStore;
import jsondb.storage.JsonMapStore.History;
import jsondb.storage.JsonMapStore.MapValue;
import jsondb.storage.JsonMapStore.Marker;
import jsondb.storage.JsonMapStore.Marker.OffHeap;
import jsondb.Client.DBObjectImpl;
import jsondb.Client.DBMapImpl;
import jsondb.TxManager;

import oodb.CommitFailed;
import oodb.Connection;
import oodb.Transaction;

import test_db.*;

import xunit.annotations.RegisterExtension;
import xunit.annotations.TestInjectables;

import xunit.assertions.assertThrows;

/**
 * General JsonMapStore tests.
 */
class JsonMapStoreTest {

    @RegisterExtension
    static TestClientProvider clientProvider = new TestClientProvider();

    @Test
    void shouldStoreMapData() {
        assert TestClient            client := clientProvider.getClient();
        TestSchema                   schema = client.testSchema;
        JsonMapStore<String, String> store  = schema.getMapStore().as(protected JsonMapStore<String, String>);
        String                       key    = "Foo";
        String                       value  = "Bar";

        assert False == schema.mapData.contains(key);
        assert False == store.load(store.lastCommit, key);

        schema.mapData.put(key, value);
        assert String committed := schema.mapData.get(key);
        assert committed == value;

        assert String storedValue := store.load(store.lastCommit, key);
        assert storedValue == value;

        reopen(closeDatabase(client), db -> {
            assert db.mapData[key] == value;
        });
    }

    @Test
    void shouldPersistKeysWithReservedFileNameChars() {
        assert TestClient client := clientProvider.getClient();
        String[] keys = ["/abW", "babW", "\\abW", "Ab/", "Ab\\", "A/W", "/", "/w", "", "\0", "?"];
        using (client.ensureConnection().createTransaction()) {
            for (String key : keys) {
                client.testSchema.mapData.put(key, key);
            }
        }

        Directory dir   = closeDatabase(client);
        String[]  names = dir.dirFor("mapData").names().toArray();
        assert names.sorted() == ["0.json", "_.json", "ab.json", "ak.json", "aw.json",
                                  "b.json", "bw.json", "kw.json", "r.json"];

        reopen(dir, schema -> {
            assert schema.mapData.size == keys.size;
            for (String key : keys) {
                assert schema.mapData[key] == key;
            }
        });
    }

    @Test
    void shouldPersistKeysWhoseFirstOrLastCharIsNotAscii() {
        assert TestClient client := clientProvider.getClient();
        // some file systems take the characters of each group for the same ones in a file name
        String[] keys = ["\u03C3", "\u03C2", "\u03A3", "s", "\u017F", "\u00E9", "ex\u0301", "\u00DF", "sxs"];
        for (String key : keys) {
            client.testSchema.mapData.put(key, key);
        }

        Directory dir = closeDatabase(client);
        for (String name : dir.dirFor("mapData").names()) {
            assert name.chars.all(ch -> ch.ascii);
        }

        reopen(dir, schema -> {
            assert schema.mapData.size == keys.size;
            for (String key : keys) {
                assert schema.mapData[key] == key;
            }
        });
    }

    @Test
    void shouldKeepKeysOfFileWhoseNameIsNotAscii() {
        assert TestClient client := clientProvider.getClient();
        client.testSchema.mapData.put("\u00E9", "old");
        Directory dir     = closeDatabase(client);
        Directory mapDir  = dir.dirFor("mapData");
        assert String name := mapDir.names().next();
        assert mapDir.fileFor(name).renameTo("\u00E9.json");

        // the second key would be in the same file if both were new
        reopen(dir, schema -> {
            assert schema.mapData["\u00E9"] == "old";
            schema.mapData.put("\u00E9", "new");
            schema.mapData.put("\u00C9", "other");
        });
        assert mapDir.names().toArray().sorted() == [name, "u233.json"].sorted();

        reopen(dir, schema -> {
            assert schema.mapData.size == 2;
            assert schema.mapData["\u00E9"] == "new";
            assert schema.mapData["\u00C9"] == "other";
        });
    }

    @Test
    void shouldRetainUnchangedEntryAfterRestartAndCleanup() {
        assert TestClient client := clientProvider.getClient();
        client.testSchema.mapData.put("a1z", "one");
        client.testSchema.mapData.put("a2z", "two");

        Directory dir = closeDatabase(client);
        reopen(dir, schema -> {
            assert schema.mapData.size == 2;
            // both keys share az.json; only the first acquires obsolete versions
            for (Int i : 1..3) {
                schema.mapData.put("a1z", $"change {i}");
            }

            val store = schema.getMapStore().as(protected JsonMapStore<String, String>);
            Int size  = store.bytesUsed;
            store.retainTx(new ArrayOrderedSet<Int>([store.lastCommit]), force=True);
            assert store.bytesUsed < size;
        });

        reopen(dir, schema -> {
            assert schema.mapData["a1z"] == "change 3";
            assert schema.mapData["a2z"] == "two";
        });
    }

    @Test
    @TestInjectables(Map:[JsonMapStore.ConfigSmallModelMaxBytes="1"])
    void shouldReadUtf8EntriesOffHeap() {
        assert TestClient client := clientProvider.getClient();
        TestSchema schema = client.testSchema;
        using (client.ensureConnection().createTransaction()) {
            schema.mapData.put("a1z", "café");
            schema.mapData.put("a2z", "東京🍵");
        }
        val store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        assert store.isValueOffHeap("a1z");
        assert store.isValueOffHeap("a2z");
        assert schema.mapData["a1z"] == "café";
        assert schema.mapData["a2z"] == "東京🍵";

        Directory dir = closeDatabase(client);
        reopen(dir, db -> {
            assert db.mapData["a1z"] == "café";
            assert db.mapData["a2z"] == "東京🍵";
            db.mapData.put("a3z", "naïve");
            assert db.mapData["a3z"] == "naïve";
            db.mapData.put("a1z", "über");
        });

        // loading the duplicate key rebuilds the file
        reopen(dir, db -> {
            assert db.mapData["a1z"] == "über";
            assert db.mapData["a2z"] == "東京🍵";
            assert db.mapData["a3z"] == "naïve";
            db.mapData.put("a1z", "雪");
            db.mapData.put("a1z", "🌨");
            val map = db.getMapStore().as(protected JsonMapStore<String, String>);
            assert map.isValueOffHeap("a2z");
            Int size = map.dataDir.size;
            map.retainTx(new ArrayOrderedSet<Int>([map.lastCommit]), force=True);
            assert map.dataDir.size < size;
            assert db.mapData["a1z"] == "🌨";
            assert db.mapData["a2z"] == "東京🍵";
            assert db.mapData["a3z"] == "naïve";
            db.mapData.put("a4z", "fin");
            assert db.mapData["a4z"] == "fin";
        });
    }

    private Directory closeDatabase(TestClient client) {
        Directory dir = client.catalog.dir;
        client.ensureConnection().close();
        client.catalog.close();
        return dir;
    }

    private void reopen(Directory dir, function void(TestSchema) check) {
        using (val catalog = test_db.createCatalog(dir)) {
            assert catalog.open();
            using (val conn = catalog.createConnection()) {
                check(conn.as(TestSchema));
            }
        }
    }

    @Test
    void shouldStoreComplexKey() {
        assert TestClient        client := clientProvider.getClient();
        TestSchema               schema = client.testSchema;
        JsonMapStore<Id, String> store  = schema.getComplexKeyMapStore().as(protected JsonMapStore<Id, String>);
        Id                       key    = new Id("One", "Two");
        String                   value  = "Foo";

        assert False == schema.complexKeyMap.contains(key);
        assert False == store.load(store.lastCommit, key);

        schema.complexKeyMap.put(key, value);
        assert String committed := schema.complexKeyMap.get(key);
        assert committed == value;

        assert String storedValue := store.load(store.lastCommit, key);
        assert storedValue == value;

        reopen(closeDatabase(client), db -> {
            assert db.complexKeyMap[key] == value;
        });
    }

    @Test
    @DBInit(/resources/test-data/db1)
    void shouldLoadSimpleMapFromOnStart() {
        assert TestClient client := clientProvider.getClient();
        TestSchema        schema =  client.testSchema;

        assert String value := schema.mapData.get("One");
        assert value == "Value-One";
    }

    @Test
    @DBInit(/resources/test-data/db1)
    void shouldLoadComplexKeyMapFromOnStart() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        Id         key    = new Id("One", "Two");
        assert String value := schema.complexKeyMap.get(key);
        assert value == "Foo";
    }

    @Test
    void shouldReturnValueFromValueFromUsingValue() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        schema.mapData.put("Foo", "Bar");

        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        assert String value := store.valueFrom(1, "Foo", "Bar");
        assert value == "Bar";
    }

    @Test
    void shouldReturnValueFromUsingDeletion() {
        assert TestClient client := clientProvider.getClient();
        TestSchema schema = client.testSchema;
        schema.mapData.put("Foo", "Bar");
        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        assert store.valueFrom(1, "Foo", Marker.Deleted) == False;
    }

    @Test
    void shouldReturnValueFromUsingDisc() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        Person     person = new Person("One", "Two", "Three");
        Int        key    = 19;

        schema.people.put(key, person);
        assert Person stored := schema.people.get(key);
        assert stored == person;

        JsonMapStore<Int, Person> store = schema.getPeopleStore().as(protected JsonMapStore<Int, Person>);
        Int                       txId  = store.lastCommit;

        // overwrite the entry so we know we are not reading it from memory
        schema.people.put(key, new Person("Four", "Five", "Six"));

        assert Person fromDisc := store.valueFrom(txId, key, Marker.OffHeap);
        assert fromDisc == person;
    }

    @Test
    @TestInjectables(Map:[JsonMapStore.ConfigSmallModelMaxFiles="100",
                          JsonMapStore.ConfigMediumModelMaxFiles="200",
                          JsonMapStore.ConfigSmallModelMaxBytes="5000",
                          JsonMapStore.ConfigMediumModelMaxBytes="15000"])
    void shouldCalculateCorrectModelSizeWhenFilesLessThanBytes() {
        assertModelSizes();
    }

    @Test
    @TestInjectables(Map:[JsonMapStore.ConfigSmallModelMaxFiles="5000",
                          JsonMapStore.ConfigMediumModelMaxFiles="15000",
                          JsonMapStore.ConfigSmallModelMaxBytes="100",
                          JsonMapStore.ConfigMediumModelMaxBytes="200"])
    void shouldCalculateCorrectModelSizeWhenFilesGreaterThanThanBytes() {
        assertModelSizes();
    }

    /**
     * Tests the model size calculation. The scenarios are:
     *
     * totalFiles                 totalBytes                 Model
     * 0                          >=0 && <=SmallMax          Small
     * 0                          >SmallMax && <=MediumMax   Medium
     * 0                          >MediumMax                 Large
     * >=0 && <=SmallMax          >=0 && <=SmallMax          Small
     * >=0 && <=SmallMax          >SmallMax && <=MediumMax   Medium
     * >=0 && <=SmallMax          >MediumMax                 Large
     * >SmallMax && <=MediumMax   >=0 && <=SmallMax          Medium
     * >SmallMax && <=MediumMax   >SmallMax && <=MediumMax   Medium
     * >SmallMax && <=MediumMax   >MediumMax                 Large
     * >MediumMax                 >=0 && <=SmallMax          Large
     * >MediumMax                 >SmallMax && <=MediumMax   Large
     * >MediumMax                 >MediumMax                 Large
     */
    private void assertModelSizes() {
        assert TestClient client := clientProvider.getClient();

        TestSchema                schema = client.testSchema;
        JsonMapStore<Int, Person> store  = schema.getPeopleStore()
                                                 .as(protected JsonMapStore<Int, Person>);

        // totalFiles = 0 and totalBytes = 0 == Small
        assert store.checkModelSize(0, 0) == Small;
        // totalFiles = 0 and totalBytes = ConfigSmallModelMaxBytes == Small
        assert store.checkModelSize(0, store.smallModelBytesMax) == Small;
        // totalFiles = 0 and totalBytes > ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(0, store.smallModelBytesMax + 1) == Medium;
        // totalFiles = 0 and totalBytes = ConfigMediumModelMaxBytes == Medium
        assert store.checkModelSize(0, store.mediumModelBytesMax) == Medium;
        // totalFiles = 0 and totalBytes > ConfigMediumModelMaxBytes == Large
        // todo change assertions to Large when we add Large model support
        assert store.checkModelSize(0, store.mediumModelBytesMax + 1) == Medium;

        // totalFiles = ConfigSmallModelMaxFiles and totalBytes = 0 == Small
        assert store.checkModelSize(store.smallModelFilesMax, 0) == Small;
        // totalFiles = ConfigSmallModelMaxFiles and totalBytes = ConfigSmallModelMaxBytes == Small
        assert store.checkModelSize(store.smallModelFilesMax, store.smallModelBytesMax) == Small;
        // totalFiles = ConfigSmallModelMaxFiles and totalBytes > ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(store.smallModelFilesMax, store.smallModelBytesMax + 1) == Medium;
        // totalFiles = ConfigSmallModelMaxFiles and totalBytes = ConfigMediumModelMaxBytes == Medium
        assert store.checkModelSize(store.smallModelFilesMax, store.mediumModelBytesMax) == Medium;
        // totalFiles = ConfigSmallModelMaxFiles and totalBytes > ConfigMediumModelMaxBytes == Large
        // todo change assertions to Large when we add Large model support
        assert store.checkModelSize(store.smallModelFilesMax, store.mediumModelBytesMax + 1) == Medium;

        // totalFiles > ConfigSmallModelMaxFiles and totalBytes = 0 == Medium
        assert store.checkModelSize(store.smallModelFilesMax + 1, 0) == Medium;
        // totalFiles > ConfigSmallModelMaxFiles and totalBytes = ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(store.smallModelFilesMax + 1, store.smallModelBytesMax) == Medium;
        // totalFiles > ConfigSmallModelMaxFiles and totalBytes > ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(store.smallModelFilesMax + 1, store.smallModelBytesMax + 1) == Medium;
        // totalFiles > ConfigSmallModelMaxFiles and totalBytes = ConfigMediumModelMaxBytes == Medium
        assert store.checkModelSize(store.smallModelFilesMax + 1, store.mediumModelBytesMax) == Medium;
        // totalFiles > ConfigSmallModelMaxFiles and totalBytes > ConfigMediumModelMaxBytes == Large
        // todo change assertions to Large when we add Large model support
        assert store.checkModelSize(store.smallModelFilesMax + 1, store.mediumModelBytesMax + 1) == Medium;

        // totalFiles = ConfigMediumModelMaxFiles and totalBytes = 0 == Medium
        assert store.checkModelSize(store.mediumModelFilesMax, 0) == Medium;
        // totalFiles = ConfigMediumModelMaxFiles and totalBytes = ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(store.mediumModelFilesMax, store.smallModelBytesMax) == Medium;
        // totalFiles = ConfigMediumModelMaxFiles and totalBytes > ConfigSmallModelMaxBytes == Medium
        assert store.checkModelSize(store.mediumModelFilesMax, store.smallModelBytesMax + 1) == Medium;
        // totalFiles = ConfigMediumModelMaxFiles and totalBytes = ConfigMediumModelMaxBytes == Medium
        assert store.checkModelSize(store.mediumModelFilesMax, store.mediumModelBytesMax) == Medium;
        // totalFiles = ConfigMediumModelMaxFiles and totalBytes > ConfigMediumModelMaxBytes == Large
        // todo change assertions to Large when we add Large model support
        assert store.checkModelSize(store.mediumModelFilesMax, store.mediumModelBytesMax + 1) == Medium;

        // totalFiles > ConfigMediumModelMaxFiles and totalBytes = 0 == Large
        // todo change all assertions to Large when we add Large model support
        assert store.checkModelSize(store.mediumModelFilesMax + 1, 0) == Medium;
        // totalFiles > ConfigMediumModelMaxFiles and totalBytes = ConfigSmallModelMaxBytes == Large
        assert store.checkModelSize(store.mediumModelFilesMax + 1, store.smallModelBytesMax) == Medium;
        // totalFiles > ConfigMediumModelMaxFiles and totalBytes > ConfigSmallModelMaxBytes == Large
        assert store.checkModelSize(store.mediumModelFilesMax + 1, store.smallModelBytesMax + 1) == Medium;
        // totalFiles > ConfigMediumModelMaxFiles and totalBytes = ConfigMediumModelMaxBytes == Large
        assert store.checkModelSize(store.mediumModelFilesMax + 1, store.mediumModelBytesMax) == Medium;
        // totalFiles > ConfigMediumModelMaxFiles and totalBytes > ConfigMediumModelMaxBytes == Large
        assert store.checkModelSize(store.mediumModelFilesMax + 1, store.mediumModelBytesMax + 1) == Medium;
    }

    @Test
    void shouldStoreValueOffHeapForMediumModel() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        Person     person = new Person("One", "Two", "Three");
        Int        key    = 19;

        JsonMapStore<Int, Person> store = schema.getPeopleStore().as(protected JsonMapStore<Int, Person>);

        // initialize the people map otherwise forcing the model type will fail
        assert schema.people.size == 0;
        // force the model to be Medium
        store.model = Medium;

        schema.people.put(key, person);
        // the value should be stored OffHeap
        assert store.isValueOffHeap(key);
        assert Person stored := schema.people.get(key);
        assert stored == person;
        // the read should not have loaded the value back into the heap
        assert store.isValueOffHeap(key);
    }

    @Test
    void shouldBeEmptyOnCreation() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        assert store.model == Empty;
    }

    @Test
    void shouldTransitionFromEmptyToSmall() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;

        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        schema.mapData.put("One", "Value-One");
        assert store.model == Small;
        assert store.isValueOffHeap("One") == False;
    }

    @Test
    void shouldTransitionFromSmallToMedium() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;

        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        // force the small file limit to be one
        store.smallModelFilesMax = 1;

        // adding first entry should remain small
        schema.mapData.put("One", "Value-One");
        assert store.model == Small;
        assert store.isValueOffHeap("One") == False;

        // adding another entry should transition to medium
        schema.mapData.put("Two", "Value-Two");
        assert store.model == Medium;
        assert store.isValueOffHeap("Two");

        // entry "One" will still be in memory as we lazily move to disc
        assert store.isValueOffHeap("One") == False;
        // after updating entry "one" it should now be on disc
        schema.mapData.put("One", "Value-One-Updated");
        assert store.isValueOffHeap("One");
    }

    @Test
    void shouldMoveValuesOffHeapAfterMaintenance() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;

        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);

        // force the small file size limit so the store transitions to a Medium model
        store.smallModelBytesMax = 22_000;
        Catalog<TestSchema> catalog = schema.catalog.as(protected Catalog<TestSchema>);
        TxManager<TestSchema> txMgr = schema.txManager.as(protected TxManager<TestSchema>);

        // the keys used to populate the DBMap, which should result in four data files
        String[] keySetOne = ["A1A", "A2A", "A3A", "B1A", "B2A", "B3A"];
        String[] keySetTwo = ["C1A", "C2A", "C3A", "D1A", "D2A", "D3A"];

        // populate the DBMap, saving off some of the transaction ids
        Int[] inUseTxIds = new Array<Int>();
        for (Int i : 0..25) {
            String value = $"Value-{i}";
            for (String key : keySetOne) {
                schema.mapData.put(key, value);
            }
        }
        for (Int i : 26..50) {
            String value = $"Value-{i}";
            for (String key : keySetOne) {
                schema.mapData.put(key, value);
                inUseTxIds.add(store.lastCommit);
            }
        }
        for (Int i : 0..25) {
            String value = $"Value-{i}";
            for (String key : keySetTwo) {
                schema.mapData.put(key, value);
                inUseTxIds.add(store.lastCommit);
            }
        }
        for (Int i : 26..50) {
            String value = $"Value-{i}";
            for (String key : keySetTwo) {
                schema.mapData.put(key, value);
                inUseTxIds.add(store.lastCommit);
            }
        }

        // there should have been enough data to transition to a Medium model
        assert store.bytesUsed == store.dataDir.size;
        assert store.model == Medium;

        // some of the data for the any of the keys and inUseTxIds should still be on-heap
        Boolean anyOnHeap = False;
        for (Int txId : inUseTxIds) {
            if (Boolean offHeap := store.isValueOffHeap(txId, "A1A"), offHeap == False) {
                anyOnHeap = True;
                break;
            }
        }
        assert anyOnHeap == True;

        // force clean-up (this would normally be done as part of the TxManager maintenance phase)
        ArrayOrderedSet<Int> txSet = new ArrayOrderedSet<Int>(txMgr.byReadId.keys.toArray(Constant));
        store.retainTx(txSet);

        // all data should now be off-heap
        for (String key : keySetOne) {
            // the value should be in the DBMap
            assert String value := schema.mapData.get(key);
            // all history for the key should be OffHeap
            for (Int txId : inUseTxIds) {
                if (Boolean offHeap := store.isValueOffHeap(txId, key)) {
                    assert offHeap == True as $"Key {key} txId {txId} is still on-heap";
                }
            }
        }

        // force clean-up, including file clean-up (this would normally be done as part
        // of the TxManager maintenance phase)
        store.retainTx(txSet, True);
        // the file size should have reduced an the model should now be Small
        assert store.model == Small;
        // entries should still be OffHeap
        assert store.isValueOffHeap("A1A");
        // now the model is Small, reading an entry will load it back to the heap
        assert String s := schema.mapData.get("A1A");
        assert store.isValueOffHeap("A1A") == False;
    }

    /**
     * This test uses a database pre-loaded with data from the
     * specified location in the `DBInit` annotation and the
     * specified catalog options supplier.
     *
     * The catalog options will configure the TestSchema DBMaps to transition
     * to a Medium model when they use more than a single data file. As the
     * file location specified contains multiple data files for the mapData
     * DBMap, the model should transition to Medium on loading.
     */
    @Test
    @DBInit(/resources/test-data/db1)
    @TestInjectables(Map:[JsonMapStore.ConfigSmallModelMaxFiles="1",
                          JsonMapStore.ConfigMediumModelMaxFiles="100"])
    void shouldBeMediumOnOpening() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;

        JsonMapStore<String, String> store = schema.getMapStore().as(protected JsonMapStore<String, String>);
        // the store will be initialized but no data loaded, it knows its file count and bytes size though,
        // so should have the correct model size
        assert store.model == Medium;
        // data is not loaded until accessed, so accessing the size property will load the data files
        assert schema.mapData.size == 2;
        assert store.isValueOffHeap("One");
        assert store.isValueOffHeap("Two");
    }

    @Test
    void shouldLoadValueBackIntoMemoryWhenModelIsSmall() {
        assert TestClient client := clientProvider.getClient();

        TestSchema schema = client.testSchema;
        Person     person = new Person("One", "Two", "Three");
        Int        key    = 19;

        JsonMapStore<Int, Person> store = schema.getPeopleStore().as(protected JsonMapStore<Int, Person>);

        // initialize the people map otherwise forcing the model type will fail
        assert schema.people.size == 0;
        // force the model to be Medium
        store.model = Medium;

        schema.people.put(key, person);
        // should have gone to disc
        assert store.isValueOffHeap(key);

        // force the model to be Small
        store.model = Small;

        assert Person stored := schema.people.get(key);
        assert stored == person;
        // get the value should load it back into memory
        assert store.isValueOffHeap(key) == False;
    }

    /**
     * Regression test for a `keys.size == size` desync in `JsonMapStore.keysAt()`.
     */
    @Test
    void shouldNotLoseHistoryKeyWhenLastPendingModSortsBeforeIt() {
        assert TestClient client := clientProvider.getClient();
        TestSchema        schema = client.testSchema;

        // seed committed history with keys that sort after the key inserted below
        schema.mapData.put("B", "existing-b");
        schema.mapData.put("C", "existing-c");

        Connection<TestSchema> conn = client.ensureConnection();
        using (conn.createTransaction()) {
            // "A" sorts before "B" and "C", and is the only (last) pending mod in this tx
            schema.mapData.put("A", "new-a");

            Int      sizeInTx = schema.mapData.size;
            String[] keysInTx = schema.mapData.keys.toArray();

            assert keysInTx.size == sizeInTx
                    as $|keysAt() undercounts by one: expected {sizeInTx} keys \
                        |({keysInTx.size} returned) -- "B" was dropped by the merge walk \
                        |because it was the histEntry pulled just before the last pending \
                        |mod ("A") was classified as Greater.
                        ;
            assert keysInTx.contains("A");
            assert keysInTx.contains("B");
            assert keysInTx.contains("C");
        }
    }

    /**
     * Regression test for a `keys.size == size` desync in `JsonMapStore.keysAt()`.
     */
    @Test
    void shouldNotDoubleCountWhenPendingModUpdatesExistingKey() {
        assert TestClient client := clientProvider.getClient();
        TestSchema        schema = client.testSchema;

        // seed enough committed keys to exercise an update among many history entries
        String[] seeded = new String[40](i -> $"key{(i + 10)}");
        for (String k : seeded) {
            schema.mapData.put(k, $"v-{k}");
        }

        // this shape previously failed when the history and modifications were zipper-merged
        String modKey = "key10";
        assert seeded.contains(modKey);

        Connection<TestSchema> conn = client.ensureConnection();
        using (conn.createTransaction()) {
            schema.mapData.put(modKey, "v-updated");

            Int      sizeInTx = schema.mapData.size;
            String[] keysInTx = schema.mapData.keys.toArray();

            assert keysInTx.size == sizeInTx
                    as $|keysAt() double-counted: size={sizeInTx} but {keysInTx.size} keys \
                        |returned.
                        ;

            // no key emitted twice
            assert new HashSet<String>(keysInTx).size == keysInTx.size
                    as "keysAt() emitted a duplicate key";

            assert sizeInTx == seeded.size;
            for (String k : seeded) {
                assert keysInTx.contains(k);
            }
        }
    }

    /**
     * Regression test for the commit path replacing a `Deleted` marker during a Small-to-Medium
     * transition.
     */
    @Test
    void shouldPreserveDeletedMarkerWhenCommitTransitionsToMedium() {
        assert TestClient client := clientProvider.getClient();
        TestSchema        schema = client.testSchema;
        JsonMapStore<String, String> store =
                schema.getMapStore().as(protected JsonMapStore<String, String>);

        String key = "delete-me";
        schema.mapData.put(key, "v");
        assert store.model == Small;

        // make the delete itself cross the size threshold
        store.smallModelBytesMax = store.bytesUsed;
        schema.mapData.remove(key);

        assert store.model == Medium;
        assert Boolean offHeap := store.isValueOffHeap(store.lastCommit, key);
        assert !offHeap;
        assert schema.mapData.contains(key) == False;

        String[] keys = schema.mapData.keys.toArray();
        assert keys.size == schema.mapData.size == 0;
        assert !keys.contains(key);
    }

    /**
     * Regression test for the maintenance path replacing an existing `Deleted` marker after a
     * Small-to-Medium transition.
     */
    @Test
    void shouldPreserveDeletedMarkerWhenMaintenanceTransitionsToMedium() {
        assert TestClient client := clientProvider.getClient();
        TestSchema        schema = client.testSchema;
        JsonMapStore<String, String> store =
                schema.getMapStore().as(protected JsonMapStore<String, String>);
        TxManager<TestSchema> txMgr = schema.txManager.as(protected TxManager<TestSchema>);

        store.smallModelFilesMax = 10;
        for (Int i : 0 ..< 10) {
            schema.mapData.put($"seed-{i}", "s");
        }
        schema.mapData.remove("seed-0");
        assert store.model == Small;
        Int deleteTx = store.lastCommit;

        // transition in a separate commit so that only maintenance processes the tombstone
        schema.mapData.put("overflow-x", "v");
        assert store.model == Medium;
        assert Boolean offHeap := store.isValueOffHeap(deleteTx, "seed-0");
        assert !offHeap;
        assert schema.mapData.contains("seed-0") == False;

        ArrayOrderedSet<Int> txSet =
                new ArrayOrderedSet<Int>(txMgr.byReadId.keys.toArray(Constant));
        store.modelAtCleanup = Small;
        store.retainTx(txSet);

        assert offHeap := store.isValueOffHeap(deleteTx, "seed-0");
        assert !offHeap;
        assert schema.mapData.contains("seed-0") == False;

        String[] keys = schema.mapData.keys.toArray();
        assert keys.size == schema.mapData.size == 10;
        assert !keys.contains("seed-0");
        assert keys.contains("overflow-x");
    }

    @Test
    void probeConcurrentMultiMapTransactionsAgainstMediumModelDoNotDesyncSize() {
        assert TestClient client := clientProvider.getClient();
        Catalog<TestSchema> catalog = client.catalog;

        TestSchema schema = client.testSchema;
        // initialize both maps otherwise forcing the model type will fail
        assert schema.mapData.size == 0;
        assert schema.people.size == 0;
        schema.getMapStore().model    = Medium;
        schema.getPeopleStore().model = Medium;

        Int iterationsPerWorker = 1500;
        Int keySpace            = 150; // deliberate overlap to force write-write conflicts

        using (new Timeout(Duration:10m)) {
            Future<Boolean>[] results = new Array();
            for (Int id : 0 ..< 12) {
                val worker = new MultiMapWorker(catalog.createClient().as(TestClient), id,
                        iterationsPerWorker, keySpace);
                @Future Boolean result = worker.run();
                results.add(&result);
            }
            for (Future<Boolean> result : results) {
                assert result.get() as "Worker committed no transactions";
            }

            val keys = schema.mapData.keys.toArray();  // <-- hangs here, intermittently, forever
            val ids  = schema.people.keys.toArray();
            assert !keys.empty;
            assert keys.size == schema.mapData.size == schema.people.size == ids.size;
            assert new HashSet<Int>(ids).size == ids.size;
            for (Int id : ids) {
                String key = $"k{id}";
                assert keys.contains(key);
                assert String value := schema.mapData.get(key);
                String[] parts = value.split('-');
                assert parts.size == 3 && parts[0] == "v";
                assert schema.people[id] == new Person($"First{parts[1]}", Null, $"Last{parts[2]}");
            }
        }
    }

    /**
     * A worker used by the probe above. Each iteration is a single explicit transaction that
     * writes (or deletes) a key in BOTH `mapData` and `people` together, so a conflict or partial
     * failure has to be reconciled across two different JsonMapStore instances within the same
     * prepare/commit cycle.
     */
    static service MultiMapWorker(TestClient client, Int workerId, Int iterations, Int keySpace) {
        @Inject Console console;

        Boolean run() {
            TestSchema              schema = client.testSchema;
            Connection<TestSchema>  conn   = client.ensureConnection();
            Int conflicts = 0;
            for (Int i : 0 ..< iterations) {
                Int    idx       = (workerId * 37 + i) % keySpace;
                String stringKey = $"k{idx}";
                try {
                    using (Transaction<TestSchema> tx = conn.createTransaction()) {
                        if (i % 5 <= 1) {
                            schema.mapData.remove(stringKey);
                            schema.people.remove(idx);
                        } else {
                            schema.mapData.put(stringKey, $"v-{workerId}-{i}");
                            schema.people.put(idx, new Person($"First{workerId}", Null, $"Last{i}"));
                        }
                    }
                } catch (CommitFailed e) {
                    // concurrent writers hitting the same keys will legitimately conflict
                    // sometimes (for example, oodb:CommitFailed/ConcurrentConflict) --
                    // that is correct OODB behavior, not the bug being probed for
                    if (e.result != ConcurrentConflict) {
                        throw e;
                    }
                    ++conflicts;
                }
                if (i % 200 == 0) {
                    console.print($"PROGRESS(multi) worker {workerId}: {i}/{iterations} (conflicts so far: {conflicts})");
                }
            }
            console.print($"PROGRESS(multi) worker {workerId}: DONE ({iterations}/{iterations}, conflicts: {conflicts})");
            return conflicts < iterations;
        }
    }
}
