import json.Lexer.Token;
import json.Mapping;
import json.ObjectInputStream;
import json.Parser;

import TxManager.NO_TX;

/**
 * Common functionality for key-based json stores.
 */
mixin KeyBasedStore<Key extends Hashable>
        into ObjectStore {
    /**
     * The files names used to store the data for the keys. For `Large` model, this map will be
     * actively purged, retaining only most recently/frequently used keys. For all other models, it
     * contains all existing keys (lazily added).
     */
    protected Map<Key, String> fileNames = new HashMap();

    /**
     * Get the file used to store data for the specified key.
     *
     * The name of a new file is ASCII and in lower case: some file systems ignore the case of a
     * letter, and how it is composed, in more ways than `lowercase` does (for example, "σ" and "ς"
     * are the same there), so any other name could be taken for that of another file.
     */
    protected String nameForKey(Key key) {
        return fileNames.computeIfAbsent(key, () -> {
            String name = key.toString();
            Int    size = name.size;
            String stem = switch (size) {
                case 0   : "_";  // empty string as a key is very rare, but allowed
                case 1, 2: fileChar(name[0]).toString();
                default  : fileChar(name[0]) + fileChar(name[size-1]);
            };
            return $"{stem}.json";
        });

        private Char fileChar(Char ch) {
            // the alphabet and code point hash must stay stable across restarts and log replay
            static String SafeChars = "0123456789abcdefghijklmnopqrstuvwxyz";
            static Int    SafeCount = SafeChars.size;

            ch = ch.lowercase;
            return switch (ch) {
                case '\0'..'\u001F', '"', '*', '/', ':', '<', '>', '?', '\\', '|':
                    SafeChars[ch.toInt() % SafeCount];
                default:
                    ch.ascii ? ch : SafeChars[ch.toInt() % SafeCount];
            };
        }
    }

    // this one-time migration facility only targets existing deployments under our control, so we
    // intentionally skip collision detection and merging
    // TODO remove this migration once all existing stores have been opened with this version
    @Override
    (Iterator<File>, Int, Int) findFiles() {
        (Iterator<File> files, Int count, Int bytes) = super();

        return files.map(file -> {
            String name = isAscii(file.name) ? file.name.toLowercase() : legacyName(file.name);
            if (name == file.name || catalog.readOnly) {
                return file;
            }

            // on a case-insensitive file system the lowercase path already works, so a case-only
            // rename requires allowOverwrite; on case-sensitive file systems we assume no two
            // data files differ only in case
            if (File renamed := file.renameTo(name, allowOverwrite=True)) {
                return renamed;
            }
            throw new IllegalState($"Unable to rename {file.path} to {name}");
        }), count, bytes;
    }

    /**
     * @return True iff the name consists only of ASCII characters
     */
    private static Boolean isAscii(String name) = name.chars.all(ch -> ch.ascii);

    /**
     * Obtain the new name for an existing file whose name is not ASCII. The file keeps its keys, so
     * the name must differ from any that [nameForKey] creates; it is always longer than those.
     */
    private static String legacyName(String name) {
        StringBuffer buf = new StringBuffer();
        for (Char ch : name[0 ..< name.size - ".json".size]) {
            buf.add('u').append(ch.toInt());
        }
        return buf.append(".json").toString();
    }

    /**
     * Find the keys of the files that were renamed by [legacyName], which [nameForKey] would
     * otherwise expect in another file if they are needed before the files are loaded.
     *
     * @param keyName  the name of the key in the json docs used by this store
     */
    private void registerLegacyKeys(String keyName, Mapping<Key> keyMapping, json.Schema jsonSchema) {
        for (File file : dataDir.files()) {
            if (!file.name.endsWith(".json") || file.name.size <= "xx.json".size) {
                continue;
            }

            try {
                using (val arrayParser = new Parser(file.contents.unpackUtf8().toReader()).expectArray()) {
                    while (!arrayParser.eof) {
                        using (val changeParser = arrayParser.expectObject()) {
                            changeParser.expectKey("tx");
                            changeParser.skipDoc();
                            changeParser.expectKey(keyName);
                            using (ObjectInputStream stream =
                                    new ObjectInputStream(jsonSchema, changeParser)) {
                                fileNames.put(keyMapping.read(stream.ensureElementInput()), file.name);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // the end of the file is damaged, which the recovery itself deals with
            }
        }
    }

    /**
     * Analyze all store files for provided seals and reconstruct their up-to-date contents.
     *
     * @param sealsByTxId  a map, keyed and ordered by transaction id, with the seal information
     * @param keyName      the name of the key in the json docs used by this store
     *
     * @return `True` iff recovery was successful
     * @return (conditional) a map of reconstructed `StringBuffer` objects per file name
     * @return (conditional) a map of last transaction id per file name
     */
    conditional (Map<String, StringBuffer>, Map<String, Int>) recoverContents(
            SkiplistMap<Int, Token[]> sealsByTxId,
            String keyName, Mapping<Key> keyMapping, json.Schema jsonSchema
            ) {
        registerLegacyKeys(keyName, keyMapping, jsonSchema);

        // first, collect all file name that are affected by the specifies seals.
        Map<String, Int> lastSealByFile = new HashMap();

        for ((Int txId, Token[] sealTokens) : sealsByTxId) {
            using (val sealParser = new Parser(sealTokens.iterator())) {
                using (val changeArrayParser = sealParser.expectArray()) {
                    while (!changeArrayParser.eof) {
                        using (val changeParser = changeArrayParser.expectObject()) {
                            Key key;

                            changeParser.expectKey(keyName);

                            using (ObjectInputStream stream =
                                    new ObjectInputStream(jsonSchema, changeParser)) {
                                key = keyMapping.read(stream.ensureElementInput());
                            }

                            lastSealByFile.put(nameForKey(key), txId);
                        }
                    }
                }
            }
        }

        assert Int firstSeal := sealsByTxId.first();

        // now find the last valid transaction in each file by parsing as far as we can

        Map<String, StringBuffer> recoveredContents = new HashMap();
        Map<String, Int>          lastTxInFile      = new HashMap();

        for ((String fileName, Int lastSeal) : lastSealByFile) {
            File file = dataDir.fileFor(fileName);

            StringBuffer buf        = new StringBuffer();
            Boolean      exists     = file.exists;
            Int          lastInFile = NO_TX;

            if (exists) {
                // find the last valid transaction in the file by parsing as far as we can
                Byte[]  bytes      = file.contents;
                String  jsonStr    = bytes.unpackUtf8();
                Parser  fileParser = new Parser(jsonStr.toReader());
                Int     endOffset  = 0;
                Boolean corrupted  = False;

                try {
                    using (val arrayParser = fileParser.expectArray()) {
                        while (!arrayParser.eof) {
                            Token endToken;
                            Int   currentTx;
                            using (val txParser = arrayParser.expectObject()) {
                                txParser.expectKey("tx");
                                currentTx = txParser.expectInt();

                                txParser.skipRemaining();
                                endToken = txParser.peek();
                            }

                            assert endToken.id == ObjectExit;
                            lastInFile = currentTx;
                            endOffset  = endToken.end.offset;
                        }
                    }
                } catch (Exception e) {
                    corrupted = True;
                }

                if (lastInFile > lastSeal) {
                    // something is really wrong; we should never be ahead of the txlog
                    catalog.log($|File {fileName} contains transaction {lastInFile},\
                                 | which is beyond the latest recovered transaction {lastSeal}
                               );
                    return False;
                }

                if (lastInFile == lastSeal) {
                    // this file doesn't need any recovery; go to the next one
                    continue;
                }

                if (corrupted && lastInFile < firstSeal) {
                    catalog.log($|File {fileName} is corrupted beyond transaction {lastInFile} and\
                                 | may contain transaction data preceding the earliest recovered\
                                 | transaction {firstSeal}
                               );
                    return False;
                }

                buf.append(jsonStr[0 ..< endOffset]).add(',');
            } else {
                buf.add('[');
            }

            recoveredContents.put(fileName, buf);
            lastTxInFile     .put(fileName, lastInFile);
        }

        return True, recoveredContents, lastTxInFile;
    }

    /**
     * Append a json record to the specified `StringBuffer`.
     */
    protected void appendChange(StringBuffer buf,  Int txId,
                                String keyName,    Token[] keyTokens,
                                String changeName, Token[] changeTokens) {
        buf.append("\n{\"tx\":")
           .append(txId)
           .add(',').add(' ').add('"')
           .append(keyName)
           .add('"').add(':');

        for (Token token : keyTokens) {
            token.appendTo(buf);
        }

        if (changeTokens.size > 0) {
            buf.add(',').add(' ').add('"')
               .append(changeName)
               .add('"').add(':');

            for (Token token : changeTokens) {
                token.appendTo(buf);
            }
        }
        buf.add('}').add(',');
    }
}
