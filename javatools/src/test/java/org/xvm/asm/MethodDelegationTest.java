package org.xvm.asm;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.File;

import java.net.URISyntaxException;

import org.junit.jupiter.api.Test;

import org.xvm.api.ModuleCompiler;

import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.TypeInfo;

/**
 * A class that delegates an interface gets a method of its own for each method it delegates. That
 * method's parameters are its own: the method it delegates to keeps its parameters.
 */
class MethodDelegationTest {
    private static final String DELEGATION = """
            module Delegation {
                interface Greeter {
                    String greet(String name);
                }

                class Wrapper(Greeter inner)
                        delegates Greeter(inner) {
                }
            }
            """;

    @Test
    void theDelegatedMethodKeepsItsParameters() throws Exception {
        var module  = compile(DELEGATION);
        var greet   = method(module, "Greeter");
        var param   = greet.getParam(0);
        var ret     = greet.getReturn(0);
        var wrapper = (ClassStructure) module.getChild("Wrapper");

        MethodStructure delegate;
        try (var _ = ConstantPool.withPool(module.getConstantPool())) {
            TypeInfo   info   = wrapper.getFormalType().ensureTypeInfo();
            MethodInfo method = info.getMethods().values().stream()
                    .filter(m -> m.getIdentity().getName().equals("greet"))
                    .findFirst().orElseThrow();
            method.ensureOptimizedMethodChain(info);
            delegate = method(module, "Wrapper");
        }

        assertNotSame(greet, delegate, "the delegate is a method of Wrapper's own");
        assertSame(greet, param.getContaining(), "the method that the delegated parameter belongs to");
        assertSame(greet, ret.getContaining(), "the method that the delegated return value belongs to");
        assertNotSame(param, delegate.getParam(0), "the delegate's parameter");
        assertNotSame(ret, delegate.getReturn(0), "the delegate's return value");
        assertSame(delegate, delegate.getParam(0).getContaining(), "the method of the delegate's parameter");
    }

    private static MethodStructure method(ModuleStructure module, String sClass) {
        var clz    = (ClassStructure) module.getChild(sClass);
        var method = clz.findMethod("greet", m -> true);
        assertNotNull(method, () -> sClass + ".greet");
        return method;
    }

    private static ModuleStructure compile(String source) throws URISyntaxException {
        var modules = MethodDelegationTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        var errs   = new ErrorList(25);
        var module = new ModuleCompiler(new DirRepository(new File(modules.toURI()), true)).compile(source, null, errs);
        assertNotNull(module, errs::toString);
        return module;
    }
}
