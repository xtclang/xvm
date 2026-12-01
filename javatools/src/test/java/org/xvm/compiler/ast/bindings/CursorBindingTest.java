package org.xvm.compiler.ast.bindings;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.Register;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Grouped call facts preserve scope, inspection state and the existing flat-record contract. */
public class CursorBindingTest {
    @Test
    public void groupedCallFactsMatchTheFlatRecord() {
        var original = fixture();
        var grouped  = original.callFacts();

        assertEquals(original.candidates(), grouped.candidates());
        assertEquals(original.callsInspected(), grouped.inspected());
        assertEquals(original.functions(), grouped.functions());
        assertEquals(original.argumentValues(), grouped.argumentValues());
        assertEquals(original.argumentProperties(), grouped.argumentProperties());
    }

    @Test
    public void independentCallUpdatesRetainEveryOtherFactAndLeaveTheOriginalAlone() {
        var expected = fixture();
        var scope    = new CursorBinding(expected.variables(), expected.thisType(), expected.instance())
                .withTypes(expected.types());
        var updated  = scope.withCandidates(expected.candidates())
                .withFunctions(expected.functions())
                .withArgumentValues(expected.argumentValues())
                .withArgumentProperties(expected.argumentProperties());

        assertEquals(expected, updated);
        assertFalse(scope.callsInspected());
        assertTrue(scope.candidates().isEmpty());
        assertTrue(scope.functions().isEmpty());
        assertTrue(scope.argumentValues().isEmpty());
        assertTrue(scope.argumentProperties().isEmpty());
        assertEquals(updated.callFacts(), updated.withTypes(List.of()).callFacts());
    }

    @Test
    public void argumentUpdatesDoNotTurnUninspectedCallsIntoRejectedCalls() {
        var expected = fixture();
        var scope    = new CursorBinding(expected.variables(), expected.thisType(), expected.instance());
        var values   = scope.withArgumentValues(expected.argumentValues())
                .withArgumentProperties(expected.argumentProperties());

        assertFalse(values.callsInspected());
        assertFalse(values.withTypes(expected.types()).callsInspected());
        assertTrue(values.withCandidates(List.of()).callsInspected());
        assertTrue(values.withFunctions(List.of()).callsInspected());
        assertEquals(values.argumentProperties(), values.withCandidates(List.of()).argumentProperties());
    }

    @Test
    public void groupedListsAreDetachedAndImmutable() {
        var expected   = fixture().callFacts();
        var candidates = new ArrayList<>(expected.candidates());
        var functions  = new ArrayList<>(expected.functions());
        var values     = new ArrayList<>(expected.argumentValues());
        var properties = new ArrayList<>(expected.argumentProperties());
        var literals   = new ArrayList<>(expected.argumentLiterals());
        var instances  = new ArrayList<>(expected.argumentExpressions());
        var facts      = new CursorBinding.CallFacts(candidates, true, functions, values, properties, literals, instances);

        List.of(candidates, functions, values, properties, literals, instances).forEach(List::clear);
        assertEquals(expected, facts);
        List.of(facts.candidates(), facts.functions(), facts.argumentValues(), facts.argumentProperties(),
                facts.argumentLiterals(), facts.argumentExpressions())
                .forEach(list -> assertThrows(UnsupportedOperationException.class, list::clear));
    }

    @Test
    public void enclosingInstanceProposalsSurviveIndependentUpdatesAndDetachFromTheirCaller() {
        var input = new ArrayList<>(List.of("this.Outer"));
        var scope = fixture().withArgumentExpressions(input).withArgumentLiterals(List.of("0"));
        input.clear();
        assertEquals(List.of("this.Outer"), scope.argumentExpressions());
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()),
                scope.withArgumentValues(List.of()), scope.withArgumentProperties(List.of()),
                scope.withTypes(List.of()), scope.withFormals(List.of()), scope.withArgumentLiterals(List.of()))
                .forEach(updated -> assertEquals(scope.argumentExpressions(), updated.argumentExpressions()));
        assertThrows(UnsupportedOperationException.class, () -> scope.argumentExpressions().clear());
        assertThrows(UnsupportedOperationException.class, () -> scope.callFacts().argumentExpressions().clear());
    }

    @Test
    public void ordinaryEnclosingFactsRemainIndependentOfCallFacts() {
        var names = new ArrayList<>(List.of("this.Owner"));
        var scope = fixture().withEnclosingExpressions(names);
        names.clear();
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()),
                scope.withArgumentValues(List.of()), scope.withArgumentProperties(List.of()),
                scope.withTypes(List.of()), scope.withFormals(List.of()), scope.withArgumentLiterals(List.of()),
                scope.withArgumentExpressions(List.of())).forEach(updated ->
                    assertEquals(List.of("this.Owner"), updated.enclosingExpressions()));
        assertThrows(UnsupportedOperationException.class, () -> scope.enclosingExpressions().clear());
    }

    @Test
    public void valueTemplatesSurviveIndependentFactUpdates() {
        var scope = fixture().withArgumentTemplates(List.of("(arg1) -> TODO()"));
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()), scope.withTypes(List.of()),
                scope.withFormals(List.of()), scope.withArgumentExpressions(List.of()),
                scope.withEnclosingExpressions(List.of()), scope.withArgumentLiterals(List.of()))
                .forEach(updated -> assertEquals(scope.argumentTemplates(), updated.argumentTemplates()));
        assertThrows(UnsupportedOperationException.class, () -> scope.argumentTemplates().clear());
    }

    private static CursorBinding fixture() {
        var file      = new FileStructure("CursorFacts");
        var pool      = file.getConstantPool();
        var identity  = file.getModule().getIdentityConstant();
        var type      = identity.getType();
        var signature = pool.ensureSignatureConstant("call", ConstantPool.NO_TYPES, ConstantPool.NO_TYPES);
        var method    = pool.ensureMethodConstant(identity, signature);
        var variable  = new CursorBinding.Variable("value", new Register(type, "value", 0), type, true);
        var candidate = new CursorBinding.Candidate(method, signature, List.of(), false);
        var function  = new CursorBinding.FunctionCandidate(pool.buildFunctionType(ConstantPool.NO_TYPES), List.of());
        var property  = new CursorBinding.Property("property", pool.ensurePropertyConstant(identity, "property"), type);
        // built in the reverse order of the updates that the tests apply, so equality also shows
        // that each update leaves the facts of the others alone
        return new CursorBinding(List.of(variable), type, true)
                .withArgumentProperties(List.of(property))
                .withArgumentValues(List.of(variable))
                .withFunctions(List.of(function))
                .withCandidates(List.of(candidate))
                .withTypes(List.of(new CursorBinding.NamedType("CursorFacts", identity)));
    }
}
