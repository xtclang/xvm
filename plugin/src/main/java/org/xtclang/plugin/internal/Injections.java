package org.xtclang.plugin.internal;

import static org.xtclang.plugin.XtcPluginConstants.XUNIT_INJECTION_PREFIX;

import org.gradle.api.InvalidUserDataException;

/**
 * The injections of a run, each {@code name=value}, as the launcher's {@code -I} takes them.
 */
public final class Injections {
    private Injections() {
    }

    /**
     * The injection of {@code value} by {@code name}; a failure for a null, as from an environment variable that is not
     * set, and for a name with a {@code =}, where the launcher would end it.
     */
    public static String of(final String name, final String value) {
        if (name == null || name.isBlank() || name.indexOf('=') >= 0) {
            throw new InvalidUserDataException("[plugin] An injection's name may not be blank or have a '=': '" + name + "'.");
        }
        if (value == null) {
            throw new InvalidUserDataException("[plugin] The injection '" + name + "' has no value: it is null.");
        }
        return name + '=' + value;
    }

    /**
     * Fails for an injection that is not {@code name=value} with a name, or whose name is reserved for xunit.
     */
    public static void check(final String injection) {
        final int equals = injection.indexOf('=');
        if (equals <= 0 || injection.substring(0, equals).isBlank()) {
            throw new InvalidUserDataException("[plugin] An injection is name=value, which '" + injection + "' is not.");
        }
        if (injection.startsWith(XUNIT_INJECTION_PREFIX)) {
            throw new InvalidUserDataException("[plugin] The injection '" + injection + "' has a name reserved for xunit: "
                + "a build may not use those that start with " + XUNIT_INJECTION_PREFIX);
        }
    }
}
