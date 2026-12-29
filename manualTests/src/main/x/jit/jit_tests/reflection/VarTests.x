/**
 * Tests for reflection.Var.
 */
class VarTests {
    void run() {
        shouldReassignLocal();
        shouldUpdatePrimitive();
        shouldAssignPendingProperty();
    }

    static class Pending {
        @Unassigned String? text;
    }

    void shouldReassignLocal() {
        String text = "first";
        Var<String> ref = &text;
        assert ref.assigned;
        assert ref.get() == "first";

        ref.set("second");
        assert text == "second";

        text = "third";
        assert ref.get() == "third";
    }

    void shouldUpdatePrimitive() {
        Int count = 0;
        Var<Int> ref = &count;
        ref.set(42);
        assert count == 42;
        ref.set(-1);
        assert count == -1;
        assert Int actual := ref.peek();
        assert actual == -1;
    }

    void shouldAssignPendingProperty() {
        Type<Pending> type = Pending;
        Pending pending = new Pending();
        Var<String?> ref = type.properties[0].of(pending).as(Var<String?>);
        assert !ref.assigned;
        assert !ref.peek();

        ref.set(Null);
        assert ref.assigned;
        assert pending.text == Null;
        assert val empty := ref.peek();
        assert empty == Null;

        ref.set("ready");
        assert pending.text == "ready";
        assert ref.get() == "ready";
    }
}
