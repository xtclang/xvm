import model.DboInfo;

import json.Mapping;

/**
 * Provides the low-level I/O for a transactional log.
 */
@Concurrent
service JsonLogStore<Element extends immutable Const>
        extends JsonLogStoreBase<Element> {
    // ----- constructors --------------------------------------------------------------------------

    construct(Catalog          catalog,
              DboInfo          info,
              Mapping<Element> elementMapping,
              Duration         expiry,
              Int              truncateSize,
              Int              maxFileSize,
              ) {
        construct JsonLogStoreBase(catalog, info, elementMapping, expiry, truncateSize, maxFileSize);
    }

    // ----- storage API exposed to the client -----------------------------------------------------

    @Override
    @Synchronized
    void append(Int txId, Element element) {
        // TODO GG: this has to be transactional
        appendNoTx(element);
    }
}
