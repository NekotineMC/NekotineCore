package fr.nekotine.botstesthost.it;

import static fr.nekotine.botstesthost.it.BotLifecycleIT.cleanUp;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.roster;
import static fr.nekotine.botstesthost.it.BotLifecycleIT.spawnLocation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fr.nekotine.botstesthost.it.BotLifecycleIT.LogCapture;
import fr.nekotine.core.bot.Bot;
import fr.nekotine.core.bot.BotRoster;
import fr.nekotine.core.bot.BotsUnavailableException;
import fr.nekotine.core.bot.internal.BotSelfTest;
import fr.nekotine.core.module.IPluginModule;
import fr.xxgoldenbluexx.paperjunitserver.PaperServer;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.function.ThrowingConsumer;

/**
 * Story 1.5: the roster's startup self-test resolves every NMS accessor of the
 * internal classes, and a failure turns bots off loudly without stopping the
 * host.
 */
class BotSelfTestIT {

	private static final Pattern PASS_LINE = Pattern
			.compile("Bots self-test passed: (\\d+) accessors in (\\d+) classes");

	private static final ClassDesc MINECRAFT_SERVER = ClassDesc.of("net.minecraft.server.MinecraftServer");

	private static final ClassDesc VEC3 = ClassDesc.of("net.minecraft.world.phys.Vec3");

	private static final ClassDesc PACKET = ClassDesc.of("net.minecraft.network.protocol.Packet");

	/** NMS classes searched by reflection for members of a given access. */
	private static final List<Class<?>> PROBED = List.of(Entity.class, MinecraftServer.class, ServerPlayer.class,
			ServerGamePacketListenerImpl.class, Connection.class, PlayerList.class);

	@Test
	void healthyRosterPasses() throws Exception {
		try (var logs = new LogCapture()) {
			var roster = PaperServer.onMain(BotRoster::new);
			try {
				assertTrue(roster.isAvailable(), "a healthy roster is unavailable: " + logs.lines);
				var matcher = logs.lines.stream().map(PASS_LINE::matcher).filter(m -> m.find()).findFirst()
						.orElseThrow(() -> new AssertionError("no pass line logged: " + logs.lines));
				assertTrue(logs.lines.stream().noneMatch(l -> l.contains("allPacketCounts")),
						"warned about a field this server has: " + logs.lines);
				assertTrue(Integer.parseInt(matcher.group(1)) > 0, "no accessor checked: " + matcher.group());
				assertTrue(Integer.parseInt(matcher.group(2)) >= 2, "fewer than 2 classes read: " + matcher.group());
				assertEquals(List.of(), PaperServer.onMain(roster::list));
			} finally {
				PaperServer.onMain(() -> {
					roster.unload();
					return null;
				});
			}
		}
		assertTrue(PaperServer.onMain(() -> roster().isAvailable()), "the host's roster is unavailable");
	}

	/**
	 * A roster the test loads itself, from a copy of the library's bots classes
	 * that it may change first: what the server lacks for them, it lacks for this
	 * roster only. The public types around the roster are the host's own.
	 */
	private static final class CopiedRoster implements AutoCloseable {

		private static final String BOT_PACKAGE = "fr/nekotine/core/bot/";

		private final Path directory;

		private final URLClassLoader loader;

		private final IPluginModule roster;

		/**
		 * @param change
		 *            receives the directory of the copied internal classes
		 */
		CopiedRoster(ThrowingConsumer<Path> change) throws Throwable {
			// Inside the server folder.
			directory = Files.createTempDirectory(Files.createDirectories(Path.of("build").toAbsolutePath()),
					"bots-self-test-copy");
			loader = new URLClassLoader(new URL[]{directory.toUri().toURL()}, BotRoster.class.getClassLoader()) {
				@Override
				protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
					synchronized (getClassLoadingLock(name)) {
						boolean copied = name.startsWith("fr.nekotine.core.bot.internal.")
								|| name.startsWith(BotRoster.class.getName());
						if (!copied) {
							return super.loadClass(name, resolve);
						}
						var loaded = findLoadedClass(name);
						return loaded != null ? loaded : findClass(name);
					}
				}
			};
			try {
				var internal = Files.createDirectories(directory.resolve(BOT_PACKAGE + "internal"));
				var jar = Path.of(BotRoster.class.getProtectionDomain().getCodeSource().getLocation().toURI());
				try (var files = FileSystems.newFileSystem(jar)) {
					for (var folder : List.of(BOT_PACKAGE, BOT_PACKAGE + "internal/")) {
						try (var classes = Files.newDirectoryStream(files.getPath(folder), "*.class")) {
							for (var file : classes) {
								Files.copy(file, directory.resolve(folder + file.getFileName()));
							}
						}
					}
				}
				change.accept(internal);
				roster = PaperServer.onMain(() -> (IPluginModule) loader.loadClass(BotRoster.class.getName())
						.getConstructor().newInstance());
			} catch (Throwable e) {
				deleteCopy();
				throw e;
			}
		}

		/** Calls a method of the roster by name: its class is not the host's. */
		Object call(String method, Object... arguments) throws Throwable {
			var target = Stream.of(roster.getClass().getMethods())
					.filter(m -> m.getName().equals(method) && m.getParameterCount() == arguments.length).findFirst()
					.orElseThrow();
			try {
				return target.invoke(roster, arguments);
			} catch (InvocationTargetException e) {
				throw e.getCause();
			}
		}

		@Override
		public void close() throws Exception {
			try {
				PaperServer.onMain(() -> {
					roster.unload();
					return null;
				});
			} finally {
				deleteCopy();
			}
		}

		private void deleteCopy() throws IOException {
			loader.close();
			try (var files = Files.walk(directory)) {
				for (var file : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(file);
				}
			}
		}
	}

	@Test
	void missingServerMemberDisablesOnlyThatRoster() throws Throwable {
		var hostRoster = roster();
		var caller = synthesize("fr.nekotine.core.bot.internal", "SynthesizedMissingCaller",
				code -> code.invokestatic(MINECRAFT_SERVER, "noSuchMethod", MethodTypeDesc.of(ConstantDescs.CD_void)));
		try (var logs = new LogCapture();
				var broken = new CopiedRoster(
						internal -> Files.write(internal.resolve("SynthesizedMissingCaller.class"), caller))) {
			var errors = logs.lines.stream().filter(l -> l.contains("Bots self-test failed")).toList();
			assertEquals(1, errors.size(), "expected one error: " + logs.lines);
			assertTrue(errors.getFirst().endsWith(": net.minecraft.server.MinecraftServer#noSuchMethod()V"),
					"error does not name the missing method, or names more: " + errors);
			assertTrue(errors.getFirst().contains("disabled"), "error does not say bots are disabled: " + errors);
			assertTrue(logs.lines.stream().noneMatch(l -> PASS_LINE.matcher(l).find()), "pass line logged");
			var location = spawnLocation();
			PaperServer.onMain(() -> {
				var hostBot = hostRoster.spawn("Bot_SelfTest", location);
				assertUnavailable(() -> broken.call("spawn", "Bot_Broken", location));
				assertUnavailable(() -> broken.call("remove", hostBot));
				assertUnavailable(() -> broken.call("list"));
				assertTrue(PaperServer.plugin().isEnabled(), "the host was disabled");
				assertEquals(List.of(hostBot), hostRoster.list(), "the host's roster stopped working");
				assertTrue(hostBot.player().isOnline());
				return null;
			});
		} finally {
			cleanUp(hostRoster);
		}
	}

	@Test
	void missingPacketCounterWarnsAndKeepsTheBots() throws Throwable {
		assertWarnsAndKeepsTheBots("allPacketCountz");
	}

	@Test
	void packetCounterOfAnotherTypeWarnsAndKeepsTheBots() throws Throwable {
		// A number, where the bots expect Paper's counter.
		assertEquals(int.class, Connection.class.getDeclaredField("receivedPackets").getType());
		assertWarnsAndKeepsTheBots("receivedPackets");
	}

	/**
	 * Loads a roster whose bots look for Paper's packet counter in {@code field}, a
	 * name as long as the true one: the class file keeps its layout.
	 */
	private static void assertWarnsAndKeepsTheBots(String field) throws Throwable {
		try (var logs = new LogCapture(); var copy = new CopiedRoster(internal -> {
			var connection = internal.resolve("BotConnection.class");
			var bytes = Files.readString(connection, StandardCharsets.ISO_8859_1);
			assertTrue(bytes.contains("allPacketCounts"), "the field's name is not in BotConnection");
			Files.writeString(connection, bytes.replace("allPacketCounts", field), StandardCharsets.ISO_8859_1);
		})) {
			var warnings = logs.lines.stream()
					.filter(l -> l.contains("net.minecraft.network.Connection#allPacketCounts")).toList();
			assertEquals(1, warnings.size(), "expected one warning naming the field: " + logs.lines);
			assertTrue(logs.lines.stream().anyMatch(l -> PASS_LINE.matcher(l).find()), "no pass line logged");
			var location = spawnLocation();
			PaperServer.onMain(() -> {
				try {
					var bot = assertInstanceOf(Bot.class, copy.call("spawn", "Bot_SelfTest", location));
					assertTrue(bot.player().isOnline(), "the bot did not join");
					return null;
				} catch (Throwable e) {
					throw new AssertionError("no bot without the packet counter", e);
				}
			});
		}
	}

	/** Builds a class whose static {@code call()} runs {@code body}. */
	private static byte[] synthesize(String packageName, String simpleName, Consumer<CodeBuilder> body) {
		// No branch, so no stack maps needed.
		return ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS).build(ClassDesc.of(packageName, simpleName),
				clazz -> clazz.withMethodBody("call", MethodTypeDesc.of(ConstantDescs.CD_void),
						ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
							body.accept(code);
							code.return_();
						}));
	}

	@Test
	void validCallsAreNotReported() throws Exception {
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedValidCaller", code -> {
			code.invokestatic(MINECRAFT_SERVER, "getServer", MethodTypeDesc.of(MINECRAFT_SERVER));
			code.pop();
			code.getstatic(VEC3, "ZERO", VEC3);
			code.invokevirtual(VEC3, "length", MethodTypeDesc.of(ConstantDescs.CD_double));
			code.pop2();
		});
		assertEquals(List.of(), BotSelfTest.check(bytes, BotRoster.class.getClassLoader()));
	}

	@Test
	void membersInheritedThroughAnInternalClassAreChecked() throws Exception {
		var botPlayer = ClassDesc.of("fr.nekotine.core.bot.internal.BotPlayer");
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedInheritedCaller", code -> {
			// Missing: inherited from nowhere.
			code.aconst_null();
			code.getfield(botPlayer, "noSuchInheritedField", ConstantDescs.CD_int);
			code.pop();
			// Valid: Entity's public field, through BotPlayer.
			code.aconst_null();
			code.getfield(botPlayer, "xo", ConstantDescs.CD_double);
			code.pop2();
			// Declared by BotPlayer itself: not an accessor, skipped even though private.
			code.aconst_null();
			code.getfield(botPlayer, "simulating", ConstantDescs.CD_boolean);
			code.pop();
		});
		assertEquals(List.of("fr.nekotine.core.bot.internal.BotPlayer#noSuchInheritedField:I"),
				BotSelfTest.check(bytes, BotRoster.class.getClassLoader()));
	}

	@Test
	void missingMembersAndClassesAreReported() throws Exception {
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedMissingCaller", code -> {
			code.invokestatic(MINECRAFT_SERVER, "noSuchMethod", MethodTypeDesc.of(ConstantDescs.CD_void));
			code.getstatic(MINECRAFT_SERVER, "noSuchField", ConstantDescs.CD_int);
			code.pop();
			code.invokestatic(ClassDesc.of("net.minecraft.NoSuchBotsClass"), "anything",
					MethodTypeDesc.of(ConstantDescs.CD_void));
			// Existing name, wrong descriptor.
			code.invokestatic(MINECRAFT_SERVER, "getServer", MethodTypeDesc.of(ConstantDescs.CD_void));
			// No no-arg constructor.
			code.new_(MINECRAFT_SERVER);
			code.dup();
			code.invokespecial(MINECRAFT_SERVER, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
			code.pop();
			// Existing field, wrong type.
			code.getstatic(VEC3, "ZERO", ConstantDescs.CD_int);
			code.pop();
		});
		var broken = BotSelfTest.check(bytes, BotRoster.class.getClassLoader());
		assertEquals(List
				.of("net.minecraft.server.MinecraftServer#noSuchMethod()V",
						"net.minecraft.server.MinecraftServer#noSuchField:I", "net.minecraft.NoSuchBotsClass",
						"net.minecraft.server.MinecraftServer#getServer()V",
						"net.minecraft.server.MinecraftServer#<init>()V", "net.minecraft.world.phys.Vec3#ZERO:I")
				.stream().sorted().toList(), broken.stream().sorted().toList());
	}

	@Test
	void kindAndAccessMismatchesAreReported() throws Exception {
		var packagePrivate = packagePrivateStaticMethod();
		var owner = ClassDesc.of(packagePrivate.getDeclaringClass().getName());
		var descriptor = MethodTypeDesc
				.ofDescriptor(MethodType.methodType(packagePrivate.getReturnType(), packagePrivate.getParameterTypes())
						.toMethodDescriptorString());
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedKindCaller", code -> {
			code.aconst_null();
			code.invokestatic(VEC3, "length", MethodTypeDesc.of(ConstantDescs.CD_double));
			code.pop2();
			code.aconst_null();
			code.invokevirtual(MINECRAFT_SERVER, "getServer", MethodTypeDesc.of(MINECRAFT_SERVER));
			code.pop();
			code.aconst_null();
			code.getfield(ClassDesc.of(ServerGamePacketListenerImpl.class.getName()), "awaitingTeleport",
					ConstantDescs.CD_int);
			code.pop();
			for (var parameter : descriptor.parameterList()) {
				switch (TypeKind.from(parameter)) {
					case LONG -> code.lconst_0();
					case FLOAT -> code.fconst_0();
					case DOUBLE -> code.dconst_0();
					case REFERENCE -> code.aconst_null();
					default -> code.iconst_0();
				}
			}
			code.invokestatic(owner, packagePrivate.getName(), descriptor);
			var returned = TypeKind.from(descriptor.returnType());
			if (returned.slotSize() == 2) {
				code.pop2();
			} else if (returned.slotSize() == 1) {
				code.pop();
			}
		});
		var broken = BotSelfTest.check(bytes, BotRoster.class.getClassLoader());
		assertEquals(
				List.of("net.minecraft.world.phys.Vec3#length()D (is instance, used as static)",
						"net.minecraft.server.MinecraftServer#getServer()Lnet/minecraft/server/MinecraftServer; "
								+ "(is static, used as instance)",
						"net.minecraft.server.network.ServerGamePacketListenerImpl#awaitingTeleport:I (private)",
						packagePrivate.getDeclaringClass().getName() + "#" + packagePrivate.getName()
								+ descriptor.descriptorString() + " (package-private)")
						.stream().sorted().toList(),
				broken.stream().sorted().toList());
	}

	/**
	 * A package-private static method of a well-known NMS class, found by
	 * reflection (Paper widens most NMS members to public).
	 */
	private static Method packagePrivateStaticMethod() {
		for (var type : PROBED) {
			for (var method : type.getDeclaredMethods()) {
				int modifiers = method.getModifiers();
				if (Modifier.isStatic(modifiers) && !Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers)
						&& !Modifier.isPrivate(modifiers) && !method.isSynthetic()) {
					return method;
				}
			}
		}
		throw new AssertionError("no package-private static method found in the probed NMS classes");
	}

	@Test
	void ownerKindAndClassAccessMismatchesAreReported() throws Exception {
		var protectedField = protectedInstanceField();
		var fieldOwner = ClassDesc.of(protectedField.getDeclaringClass().getName());
		var fieldType = ClassDesc.ofDescriptor(protectedField.getType().descriptorString());
		var hidden = nonPublicNestedClass();
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedOwnerAccessCaller", code -> {
			code.aconst_null();
			// Methodref on an interface.
			code.invokevirtual(PACKET, "isSkippable", MethodTypeDesc.of(ConstantDescs.CD_boolean));
			code.pop();
			code.aconst_null();
			// InterfaceMethodref on a class.
			code.invokeinterface(VEC3, "length", MethodTypeDesc.of(ConstantDescs.CD_double));
			code.pop2();
			code.aconst_null();
			code.getfield(fieldOwner, protectedField.getName(), fieldType);
			if (TypeKind.from(fieldType).slotSize() == 2) {
				code.pop2();
			} else {
				code.pop();
			}
			code.aconst_null();
			code.checkcast(ClassDesc.of(hidden.getName()));
			code.pop();
		});
		var broken = BotSelfTest.check(bytes, BotRoster.class.getClassLoader());
		assertEquals(List.of(
				"net.minecraft.network.protocol.Packet#isSkippable()Z (owner is an interface, referenced as a class)",
				"net.minecraft.world.phys.Vec3#length()D (owner is a class, referenced as an interface)",
				protectedField.getDeclaringClass().getName() + "#" + protectedField.getName() + ":"
						+ protectedField.getType().descriptorString() + " (protected, caller is not a subclass)",
				hidden.getName() + " (class not public)").stream().sorted().toList(),
				broken.stream().sorted().toList());
	}

	@Test
	void methodHandleKindMismatchIsReported() throws Exception {
		var bytes = synthesize("fr.nekotine.botstesthost.it", "SynthesizedHandleCaller", code -> {
			code.loadConstant(MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.VIRTUAL, MINECRAFT_SERVER,
					"getServer", MethodTypeDesc.of(MINECRAFT_SERVER)));
			code.pop();
		});
		assertEquals(List.of("net.minecraft.server.MinecraftServer#getServer()Lnet/minecraft/server/MinecraftServer; "
				+ "(is static, used as instance)"), BotSelfTest.check(bytes, BotRoster.class.getClassLoader()));
	}

	/**
	 * A protected instance field of a well-known NMS class, found by reflection.
	 */
	private static Field protectedInstanceField() {
		for (var type : PROBED) {
			for (var field : type.getDeclaredFields()) {
				int modifiers = field.getModifiers();
				if (Modifier.isProtected(modifiers) && !Modifier.isStatic(modifiers) && !field.isSynthetic()) {
					return field;
				}
			}
		}
		throw new AssertionError("no protected instance field found in the probed NMS classes");
	}

	/** A private or package-private nested class of a well-known NMS class. */
	private static Class<?> nonPublicNestedClass() {
		for (var type : PROBED) {
			for (var nested : type.getDeclaredClasses()) {
				int modifiers = nested.getModifiers();
				if (!Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers)) {
					return nested;
				}
			}
		}
		throw new AssertionError("no non-public nested class found in the probed NMS classes");
	}

	@Test
	void noInternalClassIsAFailure() throws Exception {
		var loader = BotRoster.class.getClassLoader();
		var empty = Files.createTempDirectory("bots-self-test-empty");
		try {
			var result = BotSelfTest.run(empty, loader);
			assertFalse(result.passed(), "an empty code source passed");
			assertEquals(0, result.classes());
			var missing = BotSelfTest.run(empty.resolve("missing.jar"), loader);
			assertFalse(missing.passed(), "an unreadable code source passed");
		} finally {
			Files.deleteIfExists(empty);
		}
	}

	private static void assertUnavailable(Executable call) {
		var error = assertThrows(BotsUnavailableException.class, call);
		assertTrue(error.getMessage().startsWith("Bots unavailable"), error.getMessage());
		assertTrue(error instanceof IllegalStateException);
	}
}
