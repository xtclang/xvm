/**
 * Tests for reflection.Ref.
 */
class RefTests {
    void run() {
        shouldDescribeRuntimeType(new Book());
        shouldTrackLocalVariableType();
        shouldInferLocalReference();
        shouldAllowBaseTypeReplacement();
        shouldTrackPropertyType();
        shouldDistinguishNullFromUnassigned();
        shouldCompareReferentIdentity();
        shouldComparePrimitiveValues();
    }

    static class Item {}
    static class Book extends Item {}

    static class Shelf {
        Item current = new Item();
    }

    static class Pending {
        @Unassigned String? text;
    }

    void shouldDescribeRuntimeType(Item item) {
        Ref<Item> ref = &item;
        assert ref.assigned;
        assert Item actual := ref.peek();
        assert &actual == ref;
        assert ref.get().is(Book);
        assert ref.type.isA(Book);
        assert ref.class.baseTemplate.name == "Book";
    }

    void shouldTrackLocalVariableType() {
        Item item = new Book();
        Ref<Item> ref = &item;
        assert ref.get() == item;
        checkBookReference(ref);
    }

    void shouldInferLocalReference() {
        Item item = new Book();
        val ref = &item;
        checkBookReference(ref);
    }

    void shouldAllowBaseTypeReplacement() {
        Item item = new Book();
        Var<Item> ref = &item;
        checkBookReference(ref);

        Item replacement = new Item();
        // TODO see comment on replaceItem below
        // ref.set(replacement);
        replaceItem(ref, replacement);
        assert &item == &replacement;
        assert ref.class.baseTemplate.name == "Item";
    }

    // TODO the compiler narrows ref to Var<Book> in the caller and rejects ref.set(replacement).
    //   passing it as a Var<Item> parameter avoids that narrowing.
    //   See https://github.com/xtclang/xvm/issues/1094
    void replaceItem(Var<Item> ref, Item replacement) {
        ref.set(replacement);
    }

    void checkBookReference(Ref ref) {
        assert ref.assigned;
        assert ref.Referent.isA(Item);
        assert !ref.Referent.isA(Book);
        assert ref.type.isA(Book);
        assert ref.class.baseTemplate.name == "Book";
    }

    void shouldTrackPropertyType() {
        Type<Shelf> type = Shelf;
        Shelf shelf = new Shelf();
        Ref ref = type.properties[0].of(shelf);
        assert ref.class.baseTemplate.name == "Item";
        assert !ref.type.isA(Book);

        shelf.current = new Book();
        assert ref.Referent.isA(Item);
        assert !ref.Referent.isA(Book);
        assert ref.type.isA(Book);
        assert ref.class.baseTemplate.name == "Book";
        assert ref.get().is(Book);
    }

    void shouldDistinguishNullFromUnassigned() {
        Type<Pending> type = Pending;
        Pending pending = new Pending();
        Ref ref = type.properties[0].of(pending);
        assert !ref.assigned;
        assert !ref.peek();

        pending.text = Null;
        assert ref.assigned;
        assert val empty := ref.peek();
        assert empty == Null;

        pending.text = "ready";
        assert val actual := ref.peek();
        assert actual.as(String) == "ready";
    }

    void shouldCompareReferentIdentity() {
        Item first = new Item();
        Item alias = first;
        Item other = new Item();
        assert &first == &alias;
        assert &first != &other;
    }

    void shouldComparePrimitiveValues() {
        Int first = 1000;
        Int same  = 1000;
        Int other = 1001;
        assert &first == &same;
        assert &first != &other;
    }
}
