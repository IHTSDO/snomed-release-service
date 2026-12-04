package org.ihtsdo.buildcloud.core.service.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns a configured package or file name regex into a human readable description for messages, e.g.
 * {@code <FileType>_<ContentType><PackageType(optional)>_<ContentSubType>_<Country|Namespace>_<VersionDate><.Extension(optional)>}.
 * <p>
 * Each top level named group becomes a placeholder named after the group, literal characters are kept, and character
 * classes, anchors and unnamed groups without named groups are dropped. An optional group is marked
 * {@code (optional)}, together with any literal that the group contains before its named group, e.g. the dash in
 * {@code (?:-(?<moduleId>\d+))?} gives {@code [-ModuleId(optional)]}. A pattern that can not be described this way,
 * for example one with a top level alternation, is returned unchanged.
 */
final class NamingPatternDescriber {

	/** Placeholder brackets used for package name descriptions. */
	static final Brackets PACKAGE = new Brackets('[', ']');

	/** Placeholder brackets used for file name descriptions. */
	static final Brackets FILE = new Brackets('<', '>');

	private static final String BETA_PREFIX_GROUP = "betaPrefix";

	private static final Map<String, String> LABELS = Map.of(
			BETA_PREFIX_GROUP, "x prefix if applicable",
			"countryNamespace", "Country|Namespace");

	record Brackets(char open, char close) {
	}

	private NamingPatternDescriber() {
	}

	/**
	 * @param regex    a package or file name pattern with named groups
	 * @param brackets the placeholder brackets to use
	 * @return the description, or the regex itself when it can not be described
	 */
	static String describe(String regex, Brackets brackets) {
		if (regex == null) {
			return null;
		}
		try {
			Parser parser = new Parser(regex);
			List<Node> nodes = parser.parseSequence(true);
			if (parser.position < regex.length() || nodes.stream().noneMatch(Node::hasNamedGroup)) {
				return regex;
			}
			StringBuilder description = new StringBuilder();
			nodes.forEach(node -> node.render(description, brackets));
			return description.toString();
		} catch (IllegalArgumentException e) {
			return regex;
		}
	}

	private static String label(String groupName) {
		return LABELS.getOrDefault(groupName, Character.toUpperCase(groupName.charAt(0)) + groupName.substring(1));
	}

	private interface Node {
		void render(StringBuilder out, Brackets brackets);

		default boolean hasNamedGroup() {
			return false;
		}
	}

	private record Literal(char value) implements Node {
		@Override
		public void render(StringBuilder out, Brackets brackets) {
			out.append(value);
		}
	}

	/** Anything that is not literal text, e.g. a character class; it is left out of the description. */
	private record Skipped() implements Node {
		@Override
		public void render(StringBuilder out, Brackets brackets) {
			// Not part of the description
		}
	}

	/** The {@code |} between alternatives inside a group; it is left out of the description. */
	private record Alternation() implements Node {
		@Override
		public void render(StringBuilder out, Brackets brackets) {
			// Not part of the description
		}
	}

	private record NamedGroup(String name, List<Node> children, boolean optional) implements Node {
		@Override
		public void render(StringBuilder out, Brackets brackets) {
			renderPlaceholder(out, brackets, contentPrefix(children), name, optional);
		}

		@Override
		public boolean hasNamedGroup() {
			return true;
		}
	}

	private record Group(List<Node> children, boolean optional) implements Node {
		@Override
		public void render(StringBuilder out, Brackets brackets) {
			List<NamedGroup> namedGroups = children.stream().filter(NamedGroup.class::isInstance).map(NamedGroup.class::cast).toList();
			if (optional && namedGroups.size() == 1 && children.stream().noneMatch(Group.class::isInstance)) {
				NamedGroup namedGroup = namedGroups.get(0);
				String prefix = leadingLiterals(children.subList(0, children.indexOf(namedGroup))) + contentPrefix(namedGroup.children());
				renderPlaceholder(out, brackets, prefix, namedGroup.name(), true);
			} else if (!optional || hasNamedGroup()) {
				children.forEach(child -> child.render(out, brackets));
			}
		}

		@Override
		public boolean hasNamedGroup() {
			return children.stream().anyMatch(Node::hasNamedGroup);
		}
	}

	private static void renderPlaceholder(StringBuilder out, Brackets brackets, String prefix, String groupName, boolean optional) {
		if (BETA_PREFIX_GROUP.equals(groupName)) {
			// Always written the same way, whatever the placeholder brackets
			out.append('[').append(label(groupName)).append(']');
			return;
		}
		out.append(brackets.open()).append(prefix).append(label(groupName));
		if (optional) {
			out.append("(optional)");
		}
		out.append(brackets.close());
	}

	/** The literal text a sequence starts with. */
	private static String leadingLiterals(List<Node> nodes) {
		StringBuilder literals = new StringBuilder();
		for (Node node : nodes) {
			if (!(node instanceof Literal literal)) {
				break;
			}
			literals.append(literal.value());
		}
		return literals.toString();
	}

	/**
	 * The punctuation a named group's content starts with, e.g. the dot of an extension, which is kept in front of the
	 * placeholder. Empty when the content contains alternatives, since the placeholder then stands for all of it.
	 */
	private static String contentPrefix(List<Node> children) {
		if (children.stream().anyMatch(Alternation.class::isInstance)) {
			return "";
		}
		StringBuilder prefix = new StringBuilder();
		for (Node node : children) {
			if (!(node instanceof Literal literal) || Character.isLetterOrDigit(literal.value())) {
				break;
			}
			prefix.append(literal.value());
		}
		return prefix.toString();
	}

	private static final class Parser {

		private final String regex;
		private int position;

		Parser(String regex) {
			this.regex = regex;
		}

		List<Node> parseSequence(boolean topLevel) {
			List<Node> nodes = new ArrayList<>();
			while (position < regex.length()) {
				char c = regex.charAt(position);
				if (c == ')') {
					return nodes;
				}
				if (c == '|') {
					if (topLevel) {
						throw new IllegalArgumentException("Top level alternation can not be described");
					}
					position++;
					nodes.add(new Alternation());
					continue;
				}
				Node node = parseAtom();
				nodes.add(applyQuantifier(node));
			}
			return nodes;
		}

		private Node parseAtom() {
			char c = regex.charAt(position++);
			switch (c) {
				case '^', '$', '.':
					return new Skipped();
				case '[':
					skipCharacterClass();
					return new Skipped();
				case '\\':
					return parseEscape();
				case '(':
					return parseGroup();
				default:
					return new Literal(c);
			}
		}

		private Node parseEscape() {
			if (position >= regex.length()) {
				throw new IllegalArgumentException("Dangling escape");
			}
			char escaped = regex.charAt(position++);
			return Character.isLetterOrDigit(escaped) ? new Skipped() : new Literal(escaped);
		}

		private void skipCharacterClass() {
			int depth = 1;
			while (position < regex.length() && depth > 0) {
				char c = regex.charAt(position++);
				if (c == '\\') {
					position++;
				} else if (c == '[') {
					depth++;
				} else if (c == ']') {
					depth--;
				}
			}
		}

		private Node parseGroup() {
			String name = null;
			boolean skipped = false;
			if (regex.startsWith("?<", position) && position + 2 < regex.length()
					&& regex.charAt(position + 2) != '=' && regex.charAt(position + 2) != '!') {
				int end = regex.indexOf('>', position);
				name = regex.substring(position + 2, end);
				position = end + 1;
			} else if (regex.startsWith("?", position)) {
				// (?:...) and flag groups such as (?i:...) are kept; look-arounds and other constructs are left out
				int end = position + 1;
				while (end < regex.length() && (Character.isLetter(regex.charAt(end)) || regex.charAt(end) == '-')) {
					end++;
				}
				skipped = end >= regex.length() || regex.charAt(end) != ':';
				position = skipped ? position + 1 : end + 1;
			}
			List<Node> children = parseSequence(false);
			if (position >= regex.length() || regex.charAt(position) != ')') {
				throw new IllegalArgumentException("Unclosed group");
			}
			position++;
			if (skipped) {
				return new Skipped();
			}
			return name != null ? new NamedGroup(name, children, false) : new Group(children, false);
		}

		private Node applyQuantifier(Node node) {
			if (position >= regex.length()) {
				return node;
			}
			char c = regex.charAt(position);
			boolean optional;
			if (c == '?' || c == '*') {
				optional = true;
				position++;
			} else if (c == '+') {
				optional = false;
				position++;
			} else if (c == '{') {
				int end = regex.indexOf('}', position);
				optional = regex.substring(position + 1, end).startsWith("0");
				position = end + 1;
			} else {
				return node;
			}
			if (position < regex.length() && (regex.charAt(position) == '?' || regex.charAt(position) == '+')) {
				position++;
			}
			if (node instanceof NamedGroup named) {
				return new NamedGroup(named.name(), named.children(), optional);
			}
			if (node instanceof Group group) {
				return new Group(group.children(), optional);
			}
			return node instanceof Literal && !optional ? node : new Skipped();
		}
	}
}
