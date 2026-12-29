import json.JsonArray;
import json.JsonObject;
import json.Parser;

import jsondb.TxManager;
import jsondb.TxManager.LogFileInfo;

import oodb.Connection;

import test_db.*;

import xunit.annotations.RegisterExtension;
import xunit.annotations.TestInjectables;

/**
 * Tests for the Json DB TxManager transaction log file management.
 */
class TxManagerLogTest {

    @RegisterExtension
    static TestClientProvider clientProvider = new TestClientProvider();

    @Test
    void shouldHaveTxLogAfterCommit() {
        TestSchema            schema  = getSchema();
        TxManager<TestSchema> manager = getTxManager();

        // put some data in to make sure we have some Tx log entries
        schema.mapData.put("key1", "value1");
        // there should be a single tx log file
        LogFileInfo[] logInfos = manager.getLogFileInfos();
        assert logInfos.size == 1;
        assert logInfos[0].name == TxManager.LogFileName;
        assertLogsExist(logInfos, manager.sysDir);

        File log = manager.sysDir.fileFor(TxManager.LogFileName);
        using (val parser = new Parser(log.contents.unpackUtf8().toReader())) {
            JsonArray entries = parser.parseArray();
            assert entries.size == 2;
            JsonObject commit = entries[1].as(JsonObject);
            assert commit["_v"].as(IntLiteral).toInt() == 1;
            JsonArray changes = commit["mapData"].as(JsonArray);
            assert changes.size == 1;
            JsonObject change = changes[0].as(JsonObject);
            assert change["k"] == "key1" && change["v"] == "value1";
        }
    }

    @Test
    // inject a small max log file size to force logs to roll
    @TestInjectables(Map:[TxManager.ConfigMaxLogSize="300"])
    void shouldRollTransactionLogs() {
        TestSchema            schema  = getSchema();
        TxManager<TestSchema> manager = getTxManager();

        // put some data in to make sure we have some Tx log entries
        schema.mapData.put("key1", "value1");
        // there should be a single tx log file
        LogFileInfo[] logInfos = manager.getLogFileInfos();
        assert logInfos.size == 1;
        assertLogsExist(logInfos, manager.sysDir);

        // put some data in to roll the logs
        schema.mapData.put("key2", "value2");
        schema.mapData.put("key3", "value3");
        logInfos = manager.getLogFileInfos();
        assert logInfos.size > 1;
    }

    @Test
    @TestInjectables(Map:[TxManager.ConfigMaxLogSize="10"])
    void shouldReplayCommitAfterLogRotation() {
        TestSchema schema = getSchema();
        schema.mapData.put("a1z", "one");
        assert schema.txManager.getLogFileInfos().size == 2;

        // simulate a crash after log rotation but before the map was written
        Directory dir = schema.catalog.dir.dirFor("recovery");
        using (val catalog = test_db.createCatalog(dir)) {
            Directory sysDir = catalog.sysDir.ensure();
            for (File file : schema.txManager.sysDir.files()) {
                sysDir.fileFor(file.name).contents = file.contents;
            }

            catalog.recover();
            assert catalog.txManager.lastCommitted == 1;
            using (val conn = catalog.createConnection()) {
                // both keys share az.json, so the first write must append to the recovered file
                val map = conn.as(TestSchema).mapData;
                map.put("a2z", "two");
                assert map["a1z"] == "one";
            }
        }

        using (val catalog = test_db.createCatalog(dir)) {
            assert catalog.open();
            using (val conn = catalog.createConnection()) {
                val map = conn.as(TestSchema).mapData;
                assert map.size == 2;
                assert map["a1z"] == "one";
                assert map["a2z"] == "two";
            }
        }
    }

    @Test
    @TestInjectables(Map:[TxManager.ConfigMaxLogSize="10"])
    void shouldReplayCommitIntoFileWhoseNameIsNotAscii() {
        TestSchema schema = getSchema();
        schema.mapData.put("\u00E9", "one");
        schema.mapData.put("\u00E9", "two");

        // simulate a crash before the second change was written to a map file with an old name
        Directory dir = schema.catalog.dir.dirFor("recovery");
        using (val catalog = test_db.createCatalog(dir)) {
            Directory sysDir = catalog.sysDir.ensure();
            for (File file : schema.txManager.sysDir.files()) {
                sysDir.fileFor(file.name).contents = file.contents;
            }
            Directory mapDir = dir.dirFor("mapData").ensure();
            mapDir.fileFor("\u00E9.json").contents =
                    "[\n{\"tx\":1, \"k\":\"\u00E9\", \"v\":\"one\"}\n]".utf8();

            catalog.recover();
            using (val conn = catalog.createConnection()) {
                val map = conn.as(TestSchema).mapData;
                assert map.size == 1;
                assert map["\u00E9"] == "two";
            }
            assert mapDir.names().toArray() == ["u233.json"];
        }
    }

    @Test
    void shouldKeepLogUntilRecoveryNoLongerNeedsIt() {
        assert TestClient client := clientProvider.getClient();
        val schema  = client.testSchema;
        val manager = schema.txManager.as(protected TxManager<TestSchema>);

        // rotate after the first commit, then advance the read id in the new segment
        manager.maxLogSize = 10;
        schema.mapData.put("a1z", "one");
        manager.maxLogSize = TxManager.DefaultMaxLogSize;
        schema.mapData.put("a2z", "two");
        assert manager.previousSafepoint == 0;

        LogFileInfo[] logs = manager.getLogFileInfos();
        assert logs.size == 2;
        using (client.ensureConnection().createTransaction()) {
            assert schema.mapData["a2z"] == "two";
            manager.cleanupLogfiles();
        }

        // simulate a crash with only the unarchived logs available for recovery
        Directory dir = schema.catalog.dir.dirFor("recovery");
        using (val catalog = test_db.createCatalog(dir)) {
            Directory sysDir = catalog.sysDir.ensure();
            for (File file : manager.sysDir.files()) {
                sysDir.fileFor(file.name).contents = file.contents;
            }

            catalog.recover();
            using (val conn = catalog.createConnection()) {
                val map = conn.as(TestSchema).mapData;
                assert map["a1z"] == "one";
                assert map["a2z"] == "two";
                map.put("a3z", "three");

                // recovery advanced the recorded safepoint past the first segment
                val recovered = conn.as(TestSchema).txManager.as(protected TxManager<TestSchema>);
                using (conn.createTransaction()) {
                    assert map["a3z"] == "three";
                    recovered.cleanupLogfiles();
                }
                assert sysDir.dirFor(TxManager.LogFileArchiveName).fileFor(logs[0].name).exists;
                assert recovered.getLogFileInfos().size == 1;
                assert recovered.getStatusFileContent().size == 1;
            }
        }

        using (val catalog = test_db.createCatalog(dir)) {
            assert catalog.open();
            using (val conn = catalog.createConnection()) {
                val map = conn.as(TestSchema).mapData;
                assert map.size == 3;
                assert map["a3z"] == "three";
            }
        }
    }

    @Test
    void shouldRecoverAfterStoreCommitFailure() {
        TestSchema schema  = getSchema();
        val        catalog = schema.catalog;
        val        manager = schema.txManager;

        // the key "a1z" maps to the file "az.json". Creating a directory at that path allows
        // the log append to succeed but forces the subsequent map write to fail and trigger panic()
        Directory blocker = schema.getMapStore().dataDir.dirFor("az.json").ensure();
        schema.mapData.put("a1z", "one");

        using (new Timeout(Duration:5s)) {
            while (catalog.status != Closed) {
                pause(Duration.Millisec * 10);
            }
        }

        assert manager.status == Closed;
        assert manager.lastCommitted == 1;
        assert manager.safepoint == 0;

        assert blocker.delete();
        using (val recovered = test_db.createCatalog(catalog.dir)) {
            recovered.recover();
            using (val conn = recovered.createConnection()) {
                assert conn.as(TestSchema).mapData["a1z"] == "one";
            }
        }
    }

    @Test
    void shouldOpenAfterImmediateAutoShutdown() {
        Directory   dir     = getSchema().catalog.dir.dirFor("shutdown");
        Range<Char> keys    = 'a'..'z';
        val         catalog = test_db.createCatalog(dir);
        catalog.ensureOpenDB("jsondb_test");
        val client = catalog.createClient(autoShutdown=True).as(TestClient);
        using (val conn = client.ensureConnection()) {
            val map = client.testSchema.mapData;

            // each key goes to a separate file in the same transaction
            using (conn.createTransaction()) {
                for (Char key : keys) {
                    map.put($"{key}1z", "one");
                }
            }
        }

        // all writes must be complete when close returns
        assert dir.dirFor("mapData").files().count() == keys.size;
        using (val reopened = test_db.createCatalog(dir)) {
            assert reopened.open();
            using (val conn = reopened.createConnection()) {
                assert conn.as(TestSchema).mapData.size == keys.size;
            }
        }
    }

    @Test
    // inject a very small max log file size to force logs to roll every transaction
    @TestInjectables(Map:[TxManager.ConfigMaxLogSize="10"])
    void shouldNotArchiveInUseTransactionLogs() {
        assert TestClient     client  := clientProvider.getClient();
        TestSchema            schema  =  getSchema();
        TxManager<TestSchema> manager =  getTxManager();

        assert manager := &manager.revealAs((protected TxManager<TestSchema>));

        // put some data in to make sure we have some Tx log entries
        Int txCount = 10;
        schema.mapData.put("key1", "value-0");
        using (val reader = client.catalog.createConnection()) {
            using (reader.createTransaction(readOnly=True)) {
                val snapshot = reader.as(TestSchema).mapData;
                assert snapshot["key1"] == "value-0";
                for (Int i : 1 ..< txCount) {
                    schema.mapData.put("key1", $"value-{i}");
                }

                // the first segment is needed only by the reader once the safepoint passes it
                assert manager.previousSafepoint >= 1;
                manager.cleanupLogfiles();
                assert snapshot["key1"] == "value-0";
            }
        }

        // there should be a one log file per transaction plus an empty current log
        LogFileInfo[] logInfosBefore = manager.getLogFileInfos();
        Int           logCountBefore = logInfosBefore.size;
        assert logCountBefore == txCount + 1;
        assertLogsExist(logInfosBefore, manager.sysDir);

        // trigger log file cleanup
        // we need to have a current transaction to trigger cleanup
        Connection<TestSchema> conn = client.ensureConnection();
        using (conn.createTransaction()) {
            schema.mapData.get("key1"); // this will create a readId in TxManager
            manager.cleanupLogfiles();
        }

        // there should be two log files left, the empty current file and the
        // previous timestamped file
        LogFileInfo[] logInfosAfter = manager.getLogFileInfos();
        Int           logCountAfter = logInfosAfter.size;
        assert logInfosAfter.size == 2;
        assert logInfosBefore[logCountBefore - 2] == logInfosAfter[0];
        assert logInfosBefore[logCountBefore - 1] == logInfosAfter[1];
        assertLogsExist(logInfosAfter, manager.sysDir);

        // check files are in the archive directory
        Directory archiveDir = manager.sysDir.dirFor(TxManager.LogFileArchiveName);
        for (Int i : 0 ..< (logCountBefore - logCountAfter)) {
            File logFile = archiveDir.fileFor(logInfosBefore[i].name);
            assert logFile.exists as $"Archived tx log file {logFile.name} does not exist";
        }

        // check we did not archive the current log and in-use log
        File logFile1 = archiveDir.fileFor(logInfosAfter[0].name);
        File logFile2 = archiveDir.fileFor(logInfosAfter[1].name);
        assert !logFile1.exists as $"Should not have archived {logFile1}";
        assert !logFile2.exists as $"Should not have archived {logFile2}";

        LogFileInfo[] statusInfos = manager.getStatusFileContent();
        assert statusInfos.size == 2;
    }

    @Test
    // inject a very small max log file size to force logs to roll every transaction
    @TestInjectables(Map:[TxManager.ConfigMaxLogSize="10"])
    void shouldDeleteOldArchivedFiles() {
        assert TestClient     client  := clientProvider.getClient();
        TestSchema            schema  =  getSchema();
        TxManager<TestSchema> manager =  getTxManager();

        assert manager := &manager.revealAs((protected TxManager<TestSchema>));

        // put some data in to make sure we have some Tx log entries
        Int txCount = 10;
        for (Int i : 0 ..< txCount) {
            schema.mapData.put("key1", $"value-{i}");
            // we pause to give the tx files a bit of a gap between modified times
            pause(Duration.Millisec * 500);
        }

        // trigger log file cleanup to create some archived files
        // we need to have a current transaction to trigger cleanup
        Connection<TestSchema> conn = client.ensureConnection();
        using (conn.createTransaction()) {
            schema.mapData.get("key1"); // this will create a readId in TxManager
            manager.cleanupLogfiles();
        }

        // work out the creation times of the archived files
        Directory archiveDir = manager.sysDir.dirFor(TxManager.LogFileArchiveName);
        File[]    archived   = archiveDir.files().sorted(TxManagerLogTest.fileOrderer).toArray();
        assert archived.size == txCount - 1;
        File[] oldFiles    = archived[0 ..< 3];
        File[] recentFiles = archived[3 ..< archived.size];

        // put some more data and trigger log file cleanup again
        for (Int i : 0 ..< txCount) {
            schema.mapData.put("key1", $"value-{i}");
        }
        using (conn.createTransaction()) {
            schema.mapData.get("key1"); // this will create a readId in TxManager
            // set the max age to be before the oldest archived file
            Time cutoff = archived[2].modified + (archived[3].modified - archived[2].modified) / 2;
            manager.maxLogArchiveAge = manager.clock.now - cutoff;
            manager.cleanupLogfiles();
        }

        // The files in oldFiles should have been deleted
        for (File file : oldFiles) {
            assert !file.exists as $"Archived tx log file {file.name} should have been deleted";
        }
        for (File file : recentFiles) {
            assert file.exists as $"Archived tx log file {file.name} should have been retained";
        }
    }

    /**
     * @return the protected view of the TxManager
     */
    TxManager<TestSchema> getTxManager() {
        assert TestClient            client  := clientProvider.getClient();
        assert TxManager<TestSchema> manager := client.&txManager
                .revealAs((protected TxManager<TestSchema>));
        return manager;
    }

    TestSchema getSchema() {
        assert TestClient client := clientProvider.getClient();
        return client.testSchema;
    }

    /**
     * Verify that the specified transaction logs exist.
     *
     * @param logInfos   the log file infos to check
     * @param dir        the directory the log files should be in
     */
    void assertLogsExist(LogFileInfo[] logInfos, Directory dir) {
        for (LogFileInfo logInfo : logInfos) {
            File logFile = dir.fileFor(logInfo.name);
            assert logFile.exists as $"Tx log file {logFile.name} does not exist";
        }
    }

    static Ordered fileOrderer(File file1, File file2) {
        return file1.modified <=> file2.modified;
    }

    static void pause(Duration duration) {
        @Inject Timer timer;
        @Future Tuple done;
        timer.start();
        timer.schedule(duration, () -> {done = ();});
        return done;
    }

}
