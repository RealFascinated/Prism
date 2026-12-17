package cc.fascinated.prism.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes small MaxMind DB files with IP-to-country records for tests. The tree uses 24-bit records and an IPv6 layout, the
 * same layout as GeoLite2, so the real reader parses them. Prefixes must not overlap.
 */
public final class SyntheticCountryDatabase {

	/**
	 * One network and the country it maps to.
	 *
	 * @param cidr the network in CIDR notation, IPv4 or IPv6
	 * @param isoCode the ISO 3166-1 alpha-2 code recorded for the network
	 */
	public record Network(String cidr, String isoCode) {
	}

	private static final byte[] METADATA_MARKER = {(byte) 0xAB, (byte) 0xCD, (byte) 0xEF, 'M', 'a', 'x', 'M', 'i', 'n', 'd', '.', 'c', 'o', 'm'};
	private static final int IPV6_BITS = 128;
	private static final int IPV4_PREFIX_OFFSET = 96;

	private SyntheticCountryDatabase() {
	}

	/**
	 * Writes a database file.
	 *
	 * @param file the file to create or replace
	 * @param databaseType the metadata database type, normally {@code GeoLite2-Country}
	 * @param buildEpochSeconds the build time in epoch seconds
	 * @param networks the networks to record
	 * @throws IOException when the file cannot be written
	 */
	public static void write(Path file, String databaseType, long buildEpochSeconds, List<Network> networks)
		throws IOException {
		Node root = new Node();
		for (Network network : networks) {
			insert(root, network);
		}
		List<Node> nodes = new ArrayList<>();
		collect(root, nodes);
		int nodeCount = nodes.size();
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		ByteArrayOutputStream tree = new ByteArrayOutputStream();
		for (Node node : nodes) {
			for (Object child : node.children) {
				writeRecord(tree, child, nodeCount, nodes, data);
			}
		}
		ByteArrayOutputStream file0 = new ByteArrayOutputStream();
		file0.writeBytes(tree.toByteArray());
		file0.writeBytes(new byte[16]);
		file0.writeBytes(data.toByteArray());
		file0.writeBytes(METADATA_MARKER);
		file0.writeBytes(metadata(databaseType, buildEpochSeconds, nodeCount));
		Files.createDirectories(file.getParent());
		Files.write(file, file0.toByteArray());
	}

	/**
	 * A node of the binary tree. Each child is a node, a leaf holding the country, or {@code null} for no data.
	 */
	private static final class Node {
		private final Object[] children = new Object[2];
		private int index;
	}

	/**
	 * A leaf that records one country.
	 *
	 * @param isoCode the country code
	 */
	private record Leaf(String isoCode) {
	}

	private static void insert(Node root, Network network) {
		String[] parts = network.cidr().split("/");
		byte[] address = bitsAddress(parts[0]);
		int prefix = Integer.parseInt(parts[1]);
		if (parts[0].indexOf(':') < 0) {
			prefix += IPV4_PREFIX_OFFSET;
		}
		Node node = root;
		for (int depth = 0; depth < prefix - 1; depth++) {
			int bit = bit(address, depth);
			if (node.children[bit] == null) {
				node.children[bit] = new Node();
			}
			node = (Node) node.children[bit];
		}
		node.children[bit(address, prefix - 1)] = new Leaf(network.isoCode());
	}

	/**
	 * Expands an address to 16 bytes, placing IPv4 under the IPv6 prefix that the reader maps it to.
	 */
	private static byte[] bitsAddress(String text) {
		try {
			byte[] raw = InetAddress.getByName(text).getAddress();
			if (raw.length == 16) {
				return raw;
			}
			byte[] mapped = new byte[IPV6_BITS / 8];
			System.arraycopy(raw, 0, mapped, mapped.length - raw.length, raw.length);
			return mapped;
		} catch (IOException invalid) {
			throw new IllegalArgumentException("Not an address: " + text, invalid);
		}
	}

	private static int bit(byte[] address, int depth) {
		return (address[depth / 8] >> (7 - depth % 8)) & 1;
	}

	/**
	 * Numbers the nodes breadth first, so a node's record can point at its index.
	 */
	private static void collect(Node root, List<Node> nodes) {
		List<Node> queue = new ArrayList<>();
		queue.add(root);
		for (int position = 0; position < queue.size(); position++) {
			Node node = queue.get(position);
			node.index = position;
			for (Object child : node.children) {
				if (child instanceof Node childNode) {
					queue.add(childNode);
				}
			}
		}
		nodes.addAll(queue);
	}

	private static void writeRecord(ByteArrayOutputStream tree, Object child, int nodeCount, List<Node> nodes,
		ByteArrayOutputStream data) throws IOException {
		int value;
		if (child == null) {
			value = nodeCount;
		} else if (child instanceof Node node) {
			value = node.index;
		} else {
			value = nodeCount + 16 + data.size();
			data.writeBytes(encodeLeaf(((Leaf) child).isoCode()));
		}
		tree.write((value >> 16) & 0xFF);
		tree.write((value >> 8) & 0xFF);
		tree.write(value & 0xFF);
	}

	private static byte[] encodeLeaf(String isoCode) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		writeMap(out, "country", () -> writeMap(out, "iso_code", () -> writeString(out, isoCode)));
		return out.toByteArray();
	}

	private static byte[] metadata(String databaseType, long buildEpochSeconds, int nodeCount) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(0xE0 | 9);
		writeKeyed(out, "binary_format_major_version", () -> writeUnsigned(out, 2, 5));
		writeKeyed(out, "binary_format_minor_version", () -> writeUnsigned(out, 0, 5));
		writeKeyed(out, "build_epoch", () -> writeUnsigned(out, buildEpochSeconds, 9));
		writeKeyed(out, "database_type", () -> writeString(out, databaseType));
		writeKeyed(out, "description", () -> writeMap(out, "en", () -> writeString(out, "Synthetic test database")));
		writeKeyed(out, "ip_version", () -> writeUnsigned(out, 6, 5));
		writeKeyed(out, "languages", () -> writeArray(out, () -> writeString(out, "en")));
		writeKeyed(out, "node_count", () -> writeUnsigned(out, nodeCount, 6));
		writeKeyed(out, "record_size", () -> writeUnsigned(out, 24, 5));
		return out.toByteArray();
	}

	private static void writeKeyed(ByteArrayOutputStream out, String key, Writer value) throws IOException {
		writeString(out, key);
		value.write();
	}

	private static void writeMap(ByteArrayOutputStream out, String key, Writer value) throws IOException {
		out.write((7 << 5) | 1);
		writeString(out, key);
		value.write();
	}

	private static void writeArray(ByteArrayOutputStream out, Writer element) throws IOException {
		out.write(1);
		out.write(11 - 7);
		element.write();
	}

	private static void writeString(ByteArrayOutputStream out, String text) throws IOException {
		byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
		out.write((2 << 5) | bytes.length);
		out.write(bytes);
	}

	private static void writeUnsigned(ByteArrayOutputStream out, long value, int type) throws IOException {
		int size = 0;
		for (long remaining = value; remaining > 0; remaining >>= 8) {
			size++;
		}
		if (type == 5 || type == 6 || type == 9) {
			if (type == 9) {
				out.write((0 << 5) | size);
				out.write(type - 7);
			} else {
				out.write((type << 5) | size);
			}
		}
		for (int shift = (size - 1) * 8; shift >= 0; shift -= 8) {
			out.write((int) (value >> shift) & 0xFF);
		}
	}

	/**
	 * Writes one value of the metadata or data section.
	 */
	@FunctionalInterface
	private interface Writer {
		void write() throws IOException;
	}
}
