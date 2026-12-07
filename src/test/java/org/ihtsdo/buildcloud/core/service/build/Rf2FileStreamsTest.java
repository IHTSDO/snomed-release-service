package org.ihtsdo.buildcloud.core.service.build;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class Rf2FileStreamsTest {

	@Test
	void keepsOnlyTheFirstHeaderLine() throws IOException {
		InputStream joined = Rf2FileStreams.concatenate(List.of(
				stream("id\tterm\r\n1\ten\r\n"),
				stream("id\tterm\r\n2\tfr\r\n3\tfr\r\n"),
				stream("id\tterm\r\n")));
		assertEquals("id\tterm\r\n1\ten\r\n2\tfr\r\n3\tfr\r\n", read(joined));
	}

	@Test
	void startsTheNextFileOnANewLine() throws IOException {
		InputStream joined = Rf2FileStreams.concatenate(List.of(stream("id\tterm\r\n1\ten"), stream("id\tterm\r\n2\tfr\r\n")));
		assertEquals("id\tterm\r\n1\ten\r\n2\tfr\r\n", read(joined));
	}

	@Test
	void singleOrNoStream() {
		InputStream only = stream("id\r\n");
		assertSame(only, Rf2FileStreams.concatenate(List.of(only)));
		assertNull(Rf2FileStreams.concatenate(List.of()));
	}

	private static InputStream stream(String content) {
		return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
	}

	private static String read(InputStream stream) throws IOException {
		try (stream) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
