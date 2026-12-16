package io.github.srjefers.olivine.game;

import io.github.srjefers.olivine.bench.BenchConfig;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

/**
 * Chooses the mixins Olivine applies, and first checks that the game still
 * has everything they aim at.
 *
 * <p>Mixin has two ways to treat a target it does not find, and neither will
 * do. An injector that is required stops the game at launch. One that is not
 * required is skipped without a word, and Olivine would go on with a hook
 * missing. So the check is made here, before any mixin is applied: every
 * class, field, method and call the mixins name is looked up in the game's
 * code. When one is missing no mixin is applied at all, the game starts as
 * it does without Olivine, and {@link #failure} says what was not found.
 * The mixins are not required in olivine.mixins.json, so Mixin never stops
 * the game on their account.
 *
 * <p>The mixins that time the game's calls for the benchmark are applied
 * only in a benchmark run.
 *
 * <p>The targets are read from the mixins' own annotations, so there is no
 * second list to keep in step with them. The check knows the forms Olivine
 * uses: {@code @Shadow}, {@code @Accessor} with a name, and {@code @Inject}
 * and {@code @WrapOperation} at HEAD, RETURN, TAIL or INVOKE. A mixin
 * written in another form fails the check until the form is added here.
 *
 * <p>Mixin loads this class before the game's own classes, so nothing here
 * may load one of them. They are read as bytes, the way Mixin reads them.
 */
public final class Hooks implements IMixinConfigPlugin {
	/** Applied in every run. */
	private static final List<String> MIXINS = List.of(
		"CameraMixin", "FrontendGpuDeviceAccessor", "LevelRendererMixin", "MinecraftMixin", "ScreenshotMixin");
	/** Applied only where the benchmark records frames: they time the game's blocking calls. */
	private static final List<String> TIMING_MIXINS = List.of("MinecraftTimingMixin", "VulkanCommandEncoderMixin");

	private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
	private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
	private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
	private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
	private static final String WRAP_OPERATION = "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
	/** Annotations that change the target and that the check cannot follow. */
	private static final List<String> UNKNOWN_FORMS = List.of(
		"Lorg/spongepowered/asm/mixin/injection/", "Lcom/llamalad7/mixinextras/injector/",
		"Lorg/spongepowered/asm/mixin/gen/Invoker;", "Lorg/spongepowered/asm/mixin/Overwrite;");
	/** What an injector's annotation may hold for the check to follow it. */
	private static final Set<String> INJECTOR_VALUES = Set.of("method", "at", "cancellable", "require", "expect", "allow");
	private static final Set<String> AT_VALUES = Set.of("value", "target", "ordinal");
	private static final int MOST_LISTED = 3;

	private static volatile boolean checked;
	private static volatile String failure;
	private static volatile List<String> applied = List.of();

	private String mixinPackage = "";

	/** Why none of Olivine's mixins is applied, or null when they all are. */
	public static String failure() {
		return checked ? failure : "Mixin did not load Olivine's hooks";
	}

	/** The mixins that are applied in this run. */
	public static List<String> applied() {
		return applied;
	}

	@Override
	public void onLoad(String mixinPackage) {
		this.mixinPackage = mixinPackage.isEmpty() || mixinPackage.endsWith(".") ? mixinPackage : mixinPackage + ".";
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) { }

	/** The whole list comes from here; olivine.mixins.json names no mixin. */
	@Override
	public List<String> getMixins() {
		List<String> wanted = new ArrayList<>(MIXINS);
		if (BenchConfig.MODE == BenchConfig.Mode.RUN) {
			wanted.addAll(TIMING_MIXINS);
		}
		List<String> missing = new ArrayList<>();
		try {
			for (String name : wanted) {
				this.check(name, missing);
			}
		} catch (Throwable t) {
			missing.add("the check failed with " + t);
		}
		if (!missing.isEmpty()) {
			int listed = Math.min(missing.size(), MOST_LISTED);
			failure = "the game's code is not the one Olivine was built for: " + String.join("; ", missing.subList(0, listed))
				+ (missing.size() > listed ? "; and " + (missing.size() - listed) + " more" : "");
			checked = true;
			return List.of();
		}
		applied = List.copyOf(wanted);
		checked = true;
		return wanted;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }

	// ---- the check -------------------------------------------------------

	/** Adds to {@code missing} whatever this mixin names that the game does not have. */
	private void check(String mixinName, List<String> missing) throws IOException {
		ClassNode mixin = read(this.mixinPackage + mixinName);
		if (mixin == null) {
			missing.add("no mixin " + mixinName + " in the jar");
			return;
		}
		List<String> targets = new ArrayList<>();
		AnnotationNode header = annotation(mixin.visibleAnnotations, mixin.invisibleAnnotations, MIXIN);
		for (Object type : list(header, "value")) {
			targets.add(((Type) type).getClassName());
		}
		for (Object name : list(header, "targets")) {
			targets.add(((String) name).replace('/', '.'));
		}
		if (targets.isEmpty()) {
			missing.add("the check finds no target on " + mixinName);
		}
		for (String targetName : targets) {
			ClassNode target = read(targetName);
			if (target == null) {
				missing.add("no class " + targetName);
				continue;
			}
			String in = " in " + simple(targetName);
			for (FieldNode field : mixin.fields) {
				if (annotation(field.visibleAnnotations, field.invisibleAnnotations, SHADOW) != null
					&& !hasField(target, field.name, field.desc, isStatic(field.access))) {
					missing.add("no field " + field.name + " of the same kind" + in);
				}
			}
			for (MethodNode method : mixin.methods) {
				for (AnnotationNode a : all(method.visibleAnnotations, method.invisibleAnnotations)) {
					String where = mixinName + "." + method.name;
					if (a.desc.equals(SHADOW)) {
						if (methods(target, method.name, method.desc).stream().noneMatch(m -> isStatic(m.access) == isStatic(method.access))) {
							missing.add("no method " + method.name + method.desc + " of the same kind" + in);
						}
					} else if (a.desc.equals(ACCESSOR)) {
						checkAccessor(a, method, target, where, in, missing);
					} else if (a.desc.equals(INJECT) || a.desc.equals(WRAP_OPERATION)) {
						checkInjector(a, method, target, where, in, missing);
					} else if (UNKNOWN_FORMS.stream().anyMatch(a.desc::startsWith)) {
						missing.add("the check does not cover " + simple(Type.getType(a.desc).getClassName()) + " on " + where);
					}
				}
			}
		}
	}

	/** An accessor reads or writes one field, found by its name and its type. */
	private static void checkAccessor(AnnotationNode a, MethodNode method, ClassNode target, String where, String in, List<String> missing) {
		Object name = value(a, "value");
		Type[] arguments = Type.getArgumentTypes(method.desc);
		Type result = Type.getReturnType(method.desc);
		String desc = arguments.length == 0 ? result.getDescriptor()
			: arguments.length == 1 && result.getSort() == Type.VOID ? arguments[0].getDescriptor() : null;
		if (!(name instanceof String field) || field.isEmpty() || desc == null) {
			missing.add("the check does not cover the accessor " + where);
		} else if (!hasField(target, field, desc, null)) {
			missing.add("no field " + field + " of the same type" + in);
		}
	}

	/**
	 * An injector needs each method it names, and in it each point it names.
	 * The handler must also be static exactly when the method is.
	 */
	private static void checkInjector(AnnotationNode a, MethodNode handler, ClassNode target, String where, String in, List<String> missing) {
		List<?> selectors = list(a, "method");
		List<?> points = list(a, "at");
		if (selectors.isEmpty() || points.isEmpty() || !names(a).stream().allMatch(INJECTOR_VALUES::contains)) {
			missing.add("the check does not cover the injector " + where);
			return;
		}
		for (Object item : selectors) {
			// A method is named alone or with its descriptor: "submit" or "renderFrame(Z)V".
			String selector = (String) item;
			int paren = selector.indexOf('(');
			String name = paren < 0 ? selector : selector.substring(0, paren);
			if (name.isEmpty() || !name.chars().allMatch(c -> Character.isJavaIdentifierPart(c) || c == '<' || c == '>')) {
				missing.add("the check does not cover the method \"" + selector + "\" of " + where);
				continue;
			}
			List<MethodNode> found = methods(target, name, paren < 0 ? null : selector.substring(paren));
			if (found.isEmpty()) {
				missing.add("no method " + selector + in);
			}
			for (MethodNode method : found) {
				if (isStatic(method.access) != isStatic(handler.access)) {
					missing.add("the method " + method.name + in + " is " + (isStatic(method.access) ? "static" : "not static") + " now");
					continue;
				}
				for (Object point : points) {
					String problem = pointProblem((AnnotationNode) point, method);
					if (problem != null) {
						missing.add(problem.isEmpty() ? "the check does not cover a point of " + where : problem + in + "." + method.name);
					}
				}
			}
		}
	}

	/**
	 * Looks for an injection point in a method.
	 *
	 * @return null when it is there, what is missing when it is not, and an
	 *     empty text when the point is of a form the check does not know
	 */
	private static String pointProblem(AnnotationNode at, MethodNode method) {
		if (!names(at).stream().allMatch(AT_VALUES::contains) || !(value(at, "value") instanceof String kind)) {
			return "";
		}
		switch (kind) {
			case "HEAD", "RETURN", "TAIL" -> {
				return null;
			}
			case "INVOKE" -> {
				// The call is named in full: "Lowner;name(arguments)result".
				String call = value(at, "target") instanceof String s ? s : "";
				int semicolon = call.indexOf(';');
				int paren = call.indexOf('(');
				if (!call.startsWith("L") || semicolon < 0 || paren < semicolon) {
					return "";
				}
				String owner = call.substring(1, semicolon);
				String name = call.substring(semicolon + 1, paren);
				String desc = call.substring(paren);
				int ordinal = value(at, "ordinal") instanceof Integer i ? i : -1;
				int count = 0;
				for (AbstractInsnNode instruction : method.instructions) {
					if (instruction instanceof MethodInsnNode invoke
						&& invoke.owner.equals(owner) && invoke.name.equals(name) && invoke.desc.equals(desc)) {
						count++;
					}
				}
				// Without an ordinal any call will do; with one, that many must come before it.
				return count > Math.max(ordinal, 0) ? null : "no call to " + simple(owner.replace('/', '.')) + "." + name;
			}
			default -> {
				return "";
			}
		}
	}

	// ---- reading classes and annotations ---------------------------------

	/** The class as Mixin itself would read it, or null when there is none of that name. */
	private static ClassNode read(String className) throws IOException {
		try {
			return MixinService.getService().getBytecodeProvider().getClassNode(className);
		} catch (ClassNotFoundException e) {
			return null;
		}
	}

	private static boolean isStatic(int access) {
		return (access & Opcodes.ACC_STATIC) != 0;
	}

	/** @param wantStatic null when either kind will do */
	private static boolean hasField(ClassNode target, String name, String desc, Boolean wantStatic) {
		for (FieldNode field : target.fields) {
			if (field.name.equals(name) && field.desc.equals(desc) && (wantStatic == null || wantStatic == isStatic(field.access))) {
				return true;
			}
		}
		return false;
	}

	/** @param desc null for every method of that name */
	private static List<MethodNode> methods(ClassNode target, String name, String desc) {
		List<MethodNode> found = new ArrayList<>();
		for (MethodNode method : target.methods) {
			if (method.name.equals(name) && (desc == null || method.desc.equals(desc))) {
				found.add(method);
			}
		}
		return found;
	}

	private static List<AnnotationNode> all(List<AnnotationNode> visible, List<AnnotationNode> invisible) {
		List<AnnotationNode> both = new ArrayList<>();
		if (visible != null) {
			both.addAll(visible);
		}
		if (invisible != null) {
			both.addAll(invisible);
		}
		return both;
	}

	private static AnnotationNode annotation(List<AnnotationNode> visible, List<AnnotationNode> invisible, String desc) {
		for (AnnotationNode a : all(visible, invisible)) {
			if (a.desc.equals(desc)) {
				return a;
			}
		}
		return null;
	}

	/** An annotation keeps its values as a flat list: a name, its value, the next name, and so on. */
	private static Object value(AnnotationNode a, String name) {
		if (a != null && a.values != null) {
			for (int i = 0; i + 1 < a.values.size(); i += 2) {
				if (name.equals(a.values.get(i))) {
					return a.values.get(i + 1);
				}
			}
		}
		return null;
	}

	private static List<?> list(AnnotationNode a, String name) {
		return value(a, name) instanceof List<?> list ? list : List.of();
	}

	private static List<String> names(AnnotationNode a) {
		List<String> names = new ArrayList<>();
		if (a.values != null) {
			for (int i = 0; i + 1 < a.values.size(); i += 2) {
				names.add((String) a.values.get(i));
			}
		}
		return names;
	}

	private static String simple(String className) {
		return className.substring(className.lastIndexOf('.') + 1);
	}
}
