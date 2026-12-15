package io.github.k3n0su.aismp.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReflectTest {

    @SuppressWarnings("unused")
    static class Fixture {
        static Fixture instance() {
            return new Fixture();
        }

        static Fixture nullInstance() {
            return null;
        }

        String name() {
            return "fixture";
        }

        boolean flag() {
            return true;
        }

        int arity(String a, String b) {
            return 2;
        }

        void sideEffect() {
            recorded = true;
        }

        void throwingSideEffect() {
            throw new IllegalStateException("their bug, not ours");
        }

        String explodes() {
            throw new IllegalStateException("their bug, not ours");
        }

        private final String hidden = "private value";

        boolean recorded;
    }

    static class Subclass extends Fixture {
    }

    @Nested
    @DisplayName("finding things")
    class Finding {

        @Test
        @DisplayName("a present class is found and an absent one reports absent")
        void classPresence() {
            assertTrue(Reflect.classExists("java.lang.String"));
            assertFalse(Reflect.classExists("com.example.definitely.NotHere"));
            assertTrue(Reflect.findClass("java.util.ArrayList").isPresent());
            assertTrue(Reflect.findClass("com.example.NotHere").isEmpty());
        }

        @Test
        @DisplayName("a method declared on a superclass is found")
        void superclassMethodIsFound() {
            assertTrue(Reflect.findMethod(Subclass.class, "name").isPresent());
        }

        @Test
        @DisplayName("a method is found by arity when its parameter types cannot be named")
        void arityMatching() {
            Optional<Method> found = Reflect.findMethodByArity(Fixture.class, "arity", 2);
            assertTrue(found.isPresent());
            assertTrue(Reflect.findMethodByArity(Fixture.class, "arity", 1).isEmpty(),
                    "the wrong arity must not match");
        }

        @Test
        @DisplayName("an absent method reports absent rather than throwing")
        void absentMethod() {
            assertTrue(Reflect.findMethod(Fixture.class, "renamedInVersionSeven").isEmpty());
            assertTrue(Reflect.findMethodByArity(Fixture.class, "renamedInVersionSeven", 0).isEmpty());
            assertTrue(Reflect.findMethod(null, "anything").isEmpty());
        }

        @Test
        @DisplayName("a private field is readable, since plugin internals are often not exposed")
        void privateFieldIsReadable() {
            assertEquals("private value",
                    Reflect.field(new Fixture(), "hidden").orElse(null));
            assertTrue(Reflect.field(new Fixture(), "noSuchField").isEmpty());
            assertTrue(Reflect.field(null, "hidden").isEmpty());
        }
    }

    @Nested
    @DisplayName("invoking things")
    class Invoking {

        @Test
        @DisplayName("a static factory is called and its null result reported as absent")
        void staticCall() {
            assertTrue(Reflect.callStatic(Fixture.class.getName(), "instance").isPresent());
            assertTrue(Reflect.callStatic(Fixture.class.getName(), "nullInstance").isEmpty());
            assertTrue(Reflect.callStatic("com.example.NotHere", "instance").isEmpty());
        }

        @Test
        @DisplayName("a typed result is cast, and a mismatched type reports absent")
        void typedInvocation() {
            Method name = Reflect.findMethod(Fixture.class, "name").orElseThrow();
            Fixture fixture = new Fixture();

            assertEquals("fixture", Reflect.invokeAs(String.class, name, fixture).orElse(null));
            assertTrue(Reflect.invokeAs(List.class, name, fixture).isEmpty());
        }

        @Test
        @DisplayName("a boolean result falls back rather than throwing")
        void booleanFallback() {
            Method flag = Reflect.findMethod(Fixture.class, "flag").orElseThrow();
            assertTrue(Reflect.booleanResult(flag, new Fixture(), false));
            assertFalse(Reflect.booleanResult(null, new Fixture(), false));
            assertTrue(Reflect.booleanResult(null, new Fixture(), true));
        }

        @Test
        @DisplayName("a void call reports whether it actually ran")
        void voidInvocation() {
            Fixture fixture = new Fixture();
            Method sideEffect = Reflect.findMethod(Fixture.class, "sideEffect").orElseThrow();

            assertTrue(Reflect.invokeVoid(sideEffect, fixture));
            assertTrue(fixture.recorded);
            assertFalse(Reflect.invokeVoid(null, fixture));
        }
    }

    @Nested
    @DisplayName("failures")
    class Failures {

        @Test
        @DisplayName("a third-party method that throws is swallowed rather than propagated")
        void throwingMethodIsSwallowed() {
            Fixture fixture = new Fixture();
            Method explodes = Reflect.findMethod(Fixture.class, "explodes").orElseThrow();
            Method throwingVoid = Reflect.findMethod(Fixture.class, "throwingSideEffect").orElseThrow();

            assertTrue(Reflect.invoke(explodes, fixture).isEmpty());
            assertTrue(Reflect.invokeAs(String.class, explodes, fixture).isEmpty());
            assertFalse(Reflect.invokeVoid(throwingVoid, fixture));
        }

        @Test
        @DisplayName("wrong arguments report absent rather than throwing")
        void wrongArguments() {
            Method arity = Reflect.findMethod(Fixture.class, "arity", String.class, String.class)
                    .orElseThrow();
            assertTrue(Reflect.invoke(arity, new Fixture()).isEmpty(),
                    "too few arguments must not throw");
            assertTrue(Reflect.invoke(arity, new Fixture(), 1, 2).isEmpty(),
                    "wrong argument types must not throw");
        }

        @Test
        @DisplayName("a null target on an instance method reports absent")
        void nullTarget() {
            Method name = Reflect.findMethod(Fixture.class, "name").orElseThrow();
            assertTrue(Reflect.invoke(name, null).isEmpty());
        }
    }
}
