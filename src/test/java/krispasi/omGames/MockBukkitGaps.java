package krispasi.omGames;

import static net.bytebuddy.matcher.ElementMatchers.isMethod;
import static net.bytebuddy.matcher.ElementMatchers.isPrimitive;
import static net.bytebuddy.matcher.ElementMatchers.nameEndsWith;
import static net.bytebuddy.matcher.ElementMatchers.nameStartsWith;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.not;
import static net.bytebuddy.matcher.ElementMatchers.returns;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;

/**
 * MockBukkit has not implemented every part of the server yet, and throws an exception that skips the test
 * when one is used. Most of them only change what players see, like the size of a display entity, but they
 * would make it impossible to test a whole match. This changes such methods to do nothing and return
 * something empty instead.
 *
 * <p>JUnit starts this before it loads any test, because of the file in META-INF/services.
 */
public class MockBukkitGaps implements LauncherSessionListener {
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        var hasObject = isMethod().and(not(returns(isPrimitive())));
        new AgentBuilder.Default()
                .with(AgentBuilder.TypeStrategy.Default.REDEFINE)
                .with(AgentBuilder.InitializationStrategy.NoOp.INSTANCE)
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(nameStartsWith("org.mockbukkit.mockbukkit.").and(nameEndsWith("Mock")))
                .transform((builder, type, loader, module, domain) -> builder
                        .visit(Advice.to(DoNothing.class).on(isMethod().and(returns(isPrimitive()))))
                        .visit(Advice.to(ReturnEmpty.class).on(hasObject))
                        .visit(Advice.to(CraftingGrid.class).on(named("getTopInventory")))
                        .visit(Advice.to(NoArmor.class).on(named("setArmorContents")))
                        .visit(Advice.to(OwnLocation.class).on(named("getLocation").and(returns(Location.class))))
                        .visit(Advice.to(PlainAttributes.class).on(named("serialize").and(returns(Map.class)))))
                .installOn(ByteBuddyAgent.install());
    }

    public static Object emptyValue(Method method) {
        Class<?> type = method.getReturnType();
        if (type.isArray()) {
            return Array.newInstance(type.getComponentType(), 0);
        }
        if (type == Map.class) {
            return Map.of();
        }
        if (type == Set.class) {
            return Set.of();
        }
        return type.isAssignableFrom(List.class) && type != Object.class ? List.of() : null;
    }

    public static class DoNothing {
        @Advice.OnMethodExit(onThrowable = UnimplementedOperationException.class)
        public static void exit(@Advice.Thrown(readOnly = false) Throwable thrown) {
            if (thrown instanceof UnimplementedOperationException) {
                thrown = null;
            }
        }
    }

    public static class ReturnEmpty {
        @Advice.OnMethodExit(onThrowable = UnimplementedOperationException.class)
        public static void exit(@Advice.Origin Method method,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object returned,
                                @Advice.Thrown(readOnly = false) Throwable thrown) {
            if (thrown instanceof UnimplementedOperationException) {
                thrown = null;
                returned = emptyValue(method);
            }
        }
    }

    /**
     * On a real server, players who have no menu open see their own crafting grid.
     */
    public static class CraftingGrid {
        @Advice.OnMethodExit
        public static void exit(@Advice.Return(readOnly = false) Inventory returned) {
            if (returned == null) {
                returned = Bukkit.createInventory(null, InventoryType.WORKBENCH);
            }
        }
    }

    /**
     * A real server takes null as "no armor".
     */
    public static class NoArmor {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(value = 0, readOnly = false) ItemStack[] items) {
            if (items == null) {
                items = new ItemStack[4];
            }
        }
    }

    /**
     * Attributes are stored in a way that cannot be read again, so they are left out.
     */
    public static class PlainAttributes {
        @Advice.OnMethodExit
        public static void exit(@Advice.Return(readOnly = false) Map<String, Object> returned) {
            if (returned != null && returned.containsKey("attribute-modifiers")) {
                returned = new HashMap<>(returned);
                returned.remove("attribute-modifiers");
            }
        }
    }

    /**
     * Blocks give away the location they store. Changing it would move the block.
     */
    public static class OwnLocation {
        @Advice.OnMethodExit
        public static void exit(@Advice.Return(readOnly = false) Location returned) {
            if (returned != null) {
                returned = returned.clone();
            }
        }
    }
}
