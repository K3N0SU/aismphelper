package io.github.k3n0su.aismp.integration;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;

public final class Reflect {

    private Reflect() {
    }

    public static boolean classExists(String className) {
        try {
            Class.forName(className, false, Reflect.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    public static Optional<Class<?>> findClass(String className) {
        try {
            return Optional.of(Class.forName(className));
        } catch (ClassNotFoundException | LinkageError e) {
            return Optional.empty();
        }
    }

    public static Optional<Method> findMethod(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return Optional.empty();
        }
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameters);
                method.setAccessible(true);
                return Optional.of(method);
            } catch (NoSuchMethodException | SecurityException | LinkageError ignored) {
            }
        }
        try {
            Method method = owner.getMethod(name, parameters);
            method.setAccessible(true);
            return Optional.of(method);
        } catch (NoSuchMethodException | SecurityException | LinkageError e) {
            return Optional.empty();
        }
    }

    public static Optional<Method> findMethodByArity(Class<?> owner, String name, int arity) {
        if (owner == null) {
            return Optional.empty();
        }
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == arity) {
                    method.setAccessible(true);
                    return Optional.of(method);
                }
            }
        }
        for (Method method : owner.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == arity) {
                method.setAccessible(true);
                return Optional.of(method);
            }
        }
        return Optional.empty();
    }

    public static Optional<Object> invoke(Method method, Object target, Object... arguments) {
        if (method == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(method.invoke(target, arguments));
        } catch (IllegalAccessException | LinkageError e) {
            return Optional.empty();
        } catch (InvocationTargetException e) {
            return Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public static boolean invokeVoid(Method method, Object target, Object... arguments) {
        if (method == null) {
            return false;
        }
        try {
            method.invoke(target, arguments);
            return true;
        } catch (IllegalAccessException | InvocationTargetException | LinkageError
                 | RuntimeException e) {
            return false;
        }
    }

    public static <T> Optional<T> invokeAs(Class<T> type, Method method, Object target,
                                           Object... arguments) {
        return invoke(method, target, arguments)
                .filter(type::isInstance)
                .map(type::cast);
    }

    public static Optional<Object> callStatic(String className, String methodName) {
        return findClass(className)
                .flatMap(type -> findMethod(type, methodName))
                .flatMap(method -> invoke(method, null));
    }

    public static Optional<Object> field(Object target, String name) {
        if (target == null) {
            return Optional.empty();
        }
        for (Class<?> current = target.getClass(); current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return Optional.ofNullable(field.get(target));
            } catch (NoSuchFieldException | IllegalAccessException | SecurityException
                     | LinkageError ignored) {
            }
        }
        return Optional.empty();
    }

    public static boolean booleanResult(Method method, Object target, boolean fallback,
                                        Object... arguments) {
        return invokeAs(Boolean.class, method, target, arguments).orElse(fallback);
    }
}
