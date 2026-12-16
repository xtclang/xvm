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

/**
 * Grouped call facts preserve scope, inspection state and the existing flat-record contract.
 */
public class CursorBindingTest {
    @Test
    public void groupedCallFactsMatchTheFlatRecord() {
        var original = fixture();
        var grouped  = original.callFacts();

        assertEquals(original.candidates(), grouped.candidates());
        assertEquals(original.callsInspected(), grouped.inspected());
        assertEquals(original.functions(), grouped.functions());
        assertEquals(original.argValues(), grouped.argValues());
        assertEquals(original.argProperties(), grouped.argProperties());
    }

    @Test
    public void independentCallUpdatesRetainEveryOtherFactAndLeaveTheOriginalAlone() {
        var expected = fixture();
        var scope    = new CursorBinding(expected.variables(), expected.thisType(), expected.instance())
                .withTypes(expected.types());
        var updated  = scope.withCandidates(expected.candidates())
                .withFunctions(expected.functions())
                .withArgValues(expected.argValues())
                .withArgProperties(expected.argProperties());

        assertEquals(expected, updated);
        assertFalse(scope.callsInspected());
        assertTrue(scope.candidates().isEmpty());
        assertTrue(scope.functions().isEmpty());
        assertTrue(scope.argValues().isEmpty());
        assertTrue(scope.argProperties().isEmpty());
        assertEquals(updated.callFacts(), updated.withTypes(List.of()).callFacts());
    }

    @Test
    public void argumentUpdatesDoNotTurnUninspectedCallsIntoRejectedCalls() {
        var expected = fixture();
        var scope    = new CursorBinding(expected.variables(), expected.thisType(), expected.instance());
        var values   = scope.withArgValues(expected.argValues())
                .withArgProperties(expected.argProperties());

        assertFalse(values.callsInspected());
        assertFalse(values.withTypes(expected.types()).callsInspected());
        assertTrue(values.withCandidates(List.of()).callsInspected());
        assertTrue(values.withFunctions(List.of()).callsInspected());
        assertEquals(values.argProperties(), values.withCandidates(List.of()).argProperties());
    }

    @Test
    public void groupedListsAreDetachedAndImmutable() {
        var expected   = fixture().callFacts();
        var candidates = new ArrayList<>(expected.candidates());
        var functions  = new ArrayList<>(expected.functions());
        var values     = new ArrayList<>(expected.argValues());
        var properties = new ArrayList<>(expected.argProperties());
        var literals   = new ArrayList<>(expected.argLiterals());
        var instances  = new ArrayList<>(expected.argExpressions());
        var facts      = new CursorBinding.CallFacts(candidates, true, functions, values, properties, literals, instances);

        List.of(candidates, functions, values, properties, literals, instances).forEach(List::clear);
        assertEquals(expected, facts);
        List.of(facts.candidates(), facts.functions(), facts.argValues(), facts.argProperties(),
                facts.argLiterals(), facts.argExpressions())
                .forEach(list -> assertThrows(UnsupportedOperationException.class, list::clear));
    }

    @Test
    public void enclosingInstanceProposalsSurviveIndependentUpdatesAndDetachFromTheirCaller() {
        var input = new ArrayList<>(List.of("this.Outer"));
        var scope = fixture().withArgExpressions(input).withArgLiterals(List.of("0"));
        input.clear();
        assertEquals(List.of("this.Outer"), scope.argExpressions());
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()),
                scope.withArgValues(List.of()), scope.withArgProperties(List.of()),
                scope.withTypes(List.of()), scope.withFormals(List.of()), scope.withArgLiterals(List.of()))
                .forEach(updated -> assertEquals(scope.argExpressions(), updated.argExpressions()));
        assertThrows(UnsupportedOperationException.class, () -> scope.argExpressions().clear());
        assertThrows(UnsupportedOperationException.class, () -> scope.callFacts().argExpressions().clear());
    }

    @Test
    public void ordinaryEnclosingFactsRemainIndependentOfCallFacts() {
        var names = new ArrayList<>(List.of("this.Owner"));
        var scope = fixture().withEnclosingExpressions(names);
        names.clear();
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()),
                scope.withArgValues(List.of()), scope.withArgProperties(List.of()),
                scope.withTypes(List.of()), scope.withFormals(List.of()), scope.withArgLiterals(List.of()),
                scope.withArgExpressions(List.of())).forEach(updated ->
                    assertEquals(List.of("this.Owner"), updated.enclosingExpressions()));
        assertThrows(UnsupportedOperationException.class, () -> scope.enclosingExpressions().clear());
    }

    @Test
    public void valueTemplatesSurviveIndependentFactUpdates() {
        var scope = fixture().withArgTemplates(List.of("(arg1) -> TODO()"));
        List.of(scope.withCandidates(List.of()), scope.withFunctions(List.of()), scope.withTypes(List.of()),
                scope.withFormals(List.of()), scope.withArgExpressions(List.of()),
                scope.withEnclosingExpressions(List.of()), scope.withArgLiterals(List.of()))
                .forEach(updated -> assertEquals(scope.argTemplates(), updated.argTemplates()));
        assertThrows(UnsupportedOperationException.class, () -> scope.argTemplates().clear());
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
                .withArgProperties(List.of(property))
                .withArgValues(List.of(variable))
                .withFunctions(List.of(function))
                .withCandidates(List.of(candidate))
                .withTypes(List.of(new CursorBinding.NamedType("CursorFacts", identity)));
    }
}
