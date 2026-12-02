package com.codemove.videoanalysis;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 영상 길이(초) 읽기: mp4 · mov 의 moov/mvhd 상자에서 길이를 읽는다 (외부 도구 없이).
 * 브라우저가 길이를 보내지 않았거나(다시 분석 · 고객 앱) 형식이 달라 못 읽으면 null → 초당 프레임을 낮추지 않는다.
 */
public final class VideoDuration {

	private VideoDuration() {
	}

	public static Double of(Path file) {
		try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
			return find(ch, 0, ch.size());
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static Double find(FileChannel ch, long start, long end) throws IOException {
		long p = start;
		while (p + 8 <= end) {
			ByteBuffer h = ByteBuffer.allocate(16);
			ch.read(h, p);
			h.flip();
			long size = Integer.toUnsignedLong(h.getInt());
			String type = new String(new byte[] { h.get(), h.get(), h.get(), h.get() }, java.nio.charset.StandardCharsets.US_ASCII);
			int header = 8;
			if (size == 1) {
				size = h.getLong();
				header = 16;
			} else if (size == 0) {
				size = end - p;
			}
			if (size < 8) {
				return null;
			}
			if ("moov".equals(type)) {
				return find(ch, p + header, p + size);
			}
			if ("mvhd".equals(type)) {
				ByteBuffer m = ByteBuffer.allocate(32);
				ch.read(m, p + header);
				m.flip();
				int version = m.get(0);
				long scale;
				long duration;
				if (version == 1) {
					scale = Integer.toUnsignedLong(m.getInt(20));
					duration = m.getLong(24);
				} else {
					scale = Integer.toUnsignedLong(m.getInt(12));
					duration = Integer.toUnsignedLong(m.getInt(16));
				}
				return scale == 0 ? null : (double) duration / scale;
			}
			p += size;
		}
		return null;
	}
}
