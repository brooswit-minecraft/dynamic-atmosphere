package io.github.brooswitminecraft.dynamicatmosphere.qafixture;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * The mod's own non-public members that the test tools read. They are reached by reflection so the
 * shipped mod carries no hook, accessor or wider visibility for its tests. Every entry only reads.
 * A unit test resolves each one, so renaming a member in the mod fails the build here.
 */
public enum Hidden {
    CURRENT("AtmosphereMomentum", "current", 2),
    CELL_INDEX("AtmosphereMomentum", "index", 3),
    WIND_RESPONSE("PlayerWind", "response", 1),
    WIND_KIND("EntityWindTargets", "classify", 1),
    VAPOR_SESSION("client.AtmosphereClient", "SESSION"),
    MATERIAL_SESSIONS("client.AtmosphereClient", "MATERIALS"),
    MATERIAL_CACHE("client.MaterialClientSession", "cache", 0),
    MATERIAL_NAME("client.AtmosphereRenderMaterial", "name", 0),
    MATERIAL_SELF_LIT("client.AtmosphereRenderMaterial", "selfLit", 0),
    STORED_AMOUNT("client.AtmosphereClientCache", "storedAmount", 1),
    LIGHT_FACTOR("client.PitchDarkness", "lightFactor", 3),
    LIGHT_SAMPLE("client.PitchDarknessClient", "sample", 2),
    DARKNESS_YIELDING_TO("client.PitchDarknessClient", "yieldingTo", 0);

    private static final String PACKAGE = "io.github.brooswitminecraft.dynamicatmosphere.";
    private static final int FIELD = -1;

    private final String owner, member;
    private final int parameters;
    private AccessibleObject resolved;

    Hidden(String owner, String member) { this(owner, member, FIELD); }

    Hidden(String owner, String member, int parameters) {
        this.owner = owner;
        this.member = member;
        this.parameters = parameters;
    }

    /** Finds the member without initialising its class; throws when it is missing or ambiguous. */
    synchronized AccessibleObject resolve() {
        if (resolved != null) return resolved;
        try {
            var type = Class.forName(PACKAGE + owner, false, Hidden.class.getClassLoader());
            AccessibleObject found = null;
            if (parameters == FIELD) {
                found = type.getDeclaredField(member);
            } else {
                for (var method : type.getDeclaredMethods()) {
                    if (method.isSynthetic() || !method.getName().equals(member)
                        || method.getParameterCount() != parameters) continue;
                    if (found != null) throw new IllegalStateException("Ambiguous test hook target " + this);
                    found = method;
                }
                if (found == null) throw new NoSuchMethodException(owner + "." + member);
            }
            found.setAccessible(true);
            return resolved = found;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Dynamic Atmosphere no longer has " + owner + "." + member, e);
        }
    }

    boolean isStatic() {
        var target = resolve();
        return Modifier.isStatic(target instanceof Method method ? method.getModifiers() : ((Field) target).getModifiers());
    }

    /** Reads a static field or calls a static method. */
    public <T> T read(Object... arguments) { return readFrom(null, arguments); }

    /** Reads a field of, or calls a method on, this instance. */
    @SuppressWarnings("unchecked")
    public <T> T readFrom(Object instance, Object... arguments) {
        try {
            var target = resolve();
            return (T) (target instanceof Method method ? method.invoke(instance, arguments)
                : ((Field) target).get(instance));
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(owner + "." + member + " failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot read " + owner + "." + member, e);
        }
    }
}
