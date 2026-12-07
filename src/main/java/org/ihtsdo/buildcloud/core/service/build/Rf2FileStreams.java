package org.ihtsdo.buildcloud.core.service.build;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Joins RF2 files of the same kind into one stream, e.g. the per-language Description files of a release in the legacy
 * naming convention, which together hold the content of a single Description file in the current convention.
 */
public final class Rf2FileStreams {

	private Rf2FileStreams() {
	}

	/**
	 * @param streams RF2 files with the same columns, each starting with a header line
	 * @return null if there is no stream, the stream itself if there is one, or else one stream with the header line
	 * of the first file followed by the rows of every file
	 */
	public static InputStream concatenate(List<InputStream> streams) {
		if (streams == null || streams.isEmpty()) {
			return null;
		}
		if (streams.size() == 1) {
			return streams.get(0);
		}
		return new ConcatenatedRf2InputStream(streams);
	}

	private static final class ConcatenatedRf2InputStream extends InputStream {

		private static final int LINE_FEED = '\n';
		private static final int CARRIAGE_RETURN = '\r';

		private final List<InputStream> streams = new ArrayList<>();
		private final Deque<Integer> pending = new ArrayDeque<>();
		private int index;
		private boolean skippingHeader;
		private int lastByte = LINE_FEED;

		ConcatenatedRf2InputStream(List<InputStream> streams) {
			streams.forEach(stream -> this.streams.add(new BufferedInputStream(stream)));
		}

		@Override
		public int read() throws IOException {
			while (true) {
				if (!pending.isEmpty()) {
					return pending.poll();
				}
				if (index >= streams.size()) {
					return -1;
				}
				int b = streams.get(index).read();
				if (b == -1) {
					moveToNextStream();
				} else if (skippingHeader) {
					skippingHeader = b != LINE_FEED;
				} else {
					lastByte = b;
					return b;
				}
			}
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			if (length == 0) {
				return 0;
			}
			if (pending.isEmpty() && !skippingHeader && index < streams.size()) {
				int read = streams.get(index).read(buffer, offset, length);
				if (read > 0) {
					lastByte = buffer[offset + read - 1];
					return read;
				}
			}
			int b = read();
			if (b == -1) {
				return -1;
			}
			buffer[offset] = (byte) b;
			return 1;
		}

		private void moveToNextStream() throws IOException {
			streams.get(index).close();
			index++;
			if (index < streams.size()) {
				skippingHeader = true;
				if (lastByte != LINE_FEED) {
					// Keep the last row of the previous file on its own line
					pending.add(CARRIAGE_RETURN);
					pending.add(LINE_FEED);
					lastByte = LINE_FEED;
				}
			}
		}

		@Override
		public void close() throws IOException {
			IOException failure = null;
			for (int i = index; i < streams.size(); i++) {
				try {
					streams.get(i).close();
				} catch (IOException e) {
					failure = e;
				}
			}
			index = streams.size();
			if (failure != null) {
				throw failure;
			}
		}
	}
}
