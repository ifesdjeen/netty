/*
 * Copyright 2012 The Netty Project
 *
 * The Netty Project licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package io.netty.handler.codec.compression;

import io.netty.buffer.AbstractByteBufAllocator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SnappyFrameDecoderTest {
    private EmbeddedChannel channel;

    @BeforeEach
    public void initChannel() {
        channel = new EmbeddedChannel(new SnappyFrameDecoder());
    }

    @AfterEach
    public void tearDown() {
        assertFalse(channel.finishAndReleaseAll());
    }

    @Test
    public void testReservedUnskippableChunkTypeCausesError() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            0x03, 0x01, 0x00, 0x00, 0x00
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testInvalidStreamIdentifierLength() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            -0x80, 0x05, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testInvalidStreamIdentifierValue() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            (byte) 0xff, 0x06, 0x00, 0x00, 's', 'n', 'e', 't', 't', 'y'
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testReservedSkippableBeforeStreamIdentifier() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            -0x7f, 0x06, 0x00, 0x00, 's', 'n', 'e', 't', 't', 'y'
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testUncompressedDataBeforeStreamIdentifier() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            0x01, 0x05, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() throws Throwable {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testCompressedDataBeforeStreamIdentifier() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            0x00, 0x05, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testReservedSkippableSkipsInput() {
        ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
           (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
           -0x7f, 0x05, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
        });

        assertFalse(channel.writeInbound(in));
        assertNull(channel.readInbound());

        assertFalse(in.isReadable());
    }

    @Test
    public void testUncompressedDataAppendsToOut() {
        ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
           (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
            0x01, 0x09, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
        });

        assertTrue(channel.writeInbound(in));

        ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'y' });
        ByteBuf actual = channel.readInbound();
        assertEquals(expected, actual);

        expected.release();
        actual.release();
    }

    @Test
    public void testCompressedDataDecodesAndAppendsToOut() {
        ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
           (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
            0x00, 0x0B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                  0x05, // preamble length
                  0x04 << 2, // literal tag + length
                  0x6e, 0x65, 0x74, 0x74, 0x79 // "netty"
        });

        assertTrue(channel.writeInbound(in));

        ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'y' });
        ByteBuf actual = channel.readInbound();

        assertEquals(expected, actual);

        expected.release();
        actual.release();
    }

    @Test
    public void testCompressedDataDecodesAsBytesArrive() {
        EmbeddedChannel encoder = new EmbeddedChannel(new SnappyFrameEncoder());
        byte[] data = new byte[20000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i % 7 == 0 ? i : 'a');
        }
        assertTrue(encoder.writeOutbound(Unpooled.wrappedBuffer(data)));
        ByteBuf compressed = encoder.readOutbound();
        assertFalse(encoder.finish());

        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            while (compressed.isReadable()) {
                channel.writeInbound(compressed.readRetainedSlice(1));
            }
            ByteBuf expected = Unpooled.wrappedBuffer(data);
            ByteBuf actual = channel.readInbound();
            assertEquals(expected, actual);
            assertNull(channel.readInbound());
            expected.release();
            actual.release();
        } finally {
            compressed.release();
            channel.finishAndReleaseAll();
        }
    }

    @Test
    public void testOversizedLiteralFailsBeforeChunkIsComplete() {
        final ByteBuf in = Unpooled.buffer();
        in.writeBytes(new byte[] { (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59 });
        in.writeByte(0x00).writeMediumLE(1 << 20); // 1 MiB chunk, truncated
        in.writeIntLE(0); // checksum
        in.writeByte(0x05); // preamble
        in.writeByte(62 << 2).writeMediumLE(1 << 17); // 128 KiB literal (> 64 KiB)

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testCompressedDataEndingAfterLiteralTagThrowsException() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
            0x00, 0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x05, 0x04 << 2 // ends after tag
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testCompressedDataEndingAfterCopyTagThrowsException() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
            0x00, 0x0B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x08, 0x03 << 2, 'n', 'e', 't', 't',
            0x01 // copy tag without offset
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testCompressedDataEndingAfterTagInLaterWriteThrowsException() {
        ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
            (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
            0x00, 0x0B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x08, 0x03 << 2, 'n', 'e', 't', 't'
        });
        assertFalse(channel.writeInbound(in));

        final ByteBuf tag = Unpooled.wrappedBuffer(new byte[] { 0x01 }); // last byte
        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(tag);
            }
        });
    }

    @Test
    public void testLargeLiteralStreamsWithoutBufferingInput() {
        int literalLen = 65535;
        byte[] payload = new byte[literalLen];
        for (int i = 0; i < literalLen; i++) {
            payload[i] = (byte) (i * 31 + 7);
        }

        ByteBuf stream = Unpooled.buffer();
        stream.writeBytes(STREAM_IDENTIFIER);
        stream.writeByte(0x00).writeMediumLE(4 + 3 + 1 + 2 + literalLen);
        stream.writeIntLE(checksumOf(payload));
        stream.writeByte(0xff).writeByte(0xff).writeByte(0x03); // preamble 65535
        stream.writeByte(61 << 2).writeShortLE(literalLen - 1);
        stream.writeBytes(payload);

        RecordingAllocator alloc = new RecordingAllocator();
        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        channel.config().setAllocator(alloc);
        try {
            while (stream.readableBytes() > 16384) {
                ByteBuf part = stream.readBytes(16384);
                assertFalse(channel.writeInbound(part));
                assertEquals(0, part.refCnt());
            }
            assertEquals(1, alloc.allocated.size());
            assertTrue(channel.writeInbound(stream.retain()));
            ByteBuf actual = channel.readInbound();
            ByteBuf expected = Unpooled.wrappedBuffer(payload);
            try {
                assertEquals(expected, actual);
            } finally {
                expected.release();
                actual.release();
            }
        } finally {
            stream.release();
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    @Test
    public void testTruncatedPreambleThrowsException() {
        final ByteBuf in = Unpooled.wrappedBuffer(compressedStream(0, new byte[] { (byte) 0x80 }));
        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @Test
    public void testEmptyPreambleWithTrailingBytesThrowsException() {
        final ByteBuf in = emptyPreambleChunkStart(0, 1000, 10);
        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
        assertNull(channel.readInbound());
    }

    @Test
    public void testCompressedDataEndingInTruncatedElementThrowsException() {
        final ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
                (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
                0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x05, // preamble length
                0x04 << 2, // literal truncated by chunk length
                0x6e, 0x65, 0x74, 0x74, 0x79
        });

        assertThrows(DecompressionException.class, new Executable() {
            @Override
            public void execute() {
                channel.writeInbound(in);
            }
        });
    }

    @ParameterizedTest
    @CsvSource({
            "false, 0", "false, 1", "false, 2", "false, 3", "false, 4",
            "true, 0", "true, 1", "true, 2", "true, 3", "true, 4"
    })
    public void testCompressedDataWithTooShortChunkLengthThrowsException(
            boolean validateChecksums, int chunkLength) {
        assertInvalidChunkLength(validateChecksums, (byte) 0x00, chunkLength);
    }

    @ParameterizedTest
    @CsvSource({
            "false, 0", "false, 1", "false, 2", "false, 3",
            "true, 0", "true, 1", "true, 2", "true, 3"
    })
    public void testUncompressedDataWithTooShortChunkLengthThrowsException(
            boolean validateChecksums, int chunkLength) {
        assertInvalidChunkLength(validateChecksums, (byte) 0x01, chunkLength);
    }

    // The following two tests differ in only the checksum provided for the literal
    // uncompressed string "netty"

    @Test
    public void testInvalidChecksumThrowsException() {
        final EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            // checksum here is presented as 0
            final ByteBuf in = Unpooled.wrappedBuffer(new byte[]{
                    (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
                    0x01, 0x09, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
            });

            assertThrows(DecompressionException.class, new Executable() {
                @Override
                public void execute() {
                    channel.writeInbound(in);
                }
            });
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    public void testInvalidChecksumDoesNotThrowException() {
        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            // checksum here is presented as a282986f (little endian)
            ByteBuf in = Unpooled.wrappedBuffer(new byte[]{
                    (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59,
                    0x01, 0x09, 0x00, 0x00, 0x6f, -0x68, 0x2e, -0x47, 'n', 'e', 't', 't', 'y'
            });

            assertTrue(channel.writeInbound(in));
            ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'y' });
            ByteBuf actual = channel.readInbound();
            assertEquals(expected, actual);

            expected.release();
            actual.release();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static final byte[] STREAM_IDENTIFIER = {
            (byte) 0xff, 0x06, 0x00, 0x00, 0x73, 0x4e, 0x61, 0x50, 0x70, 0x59
    };

    // "nett" + 1-byte copy -> "nettnett"
    private static final byte[] COPY_1_BODY = { 0x08, 0x03 << 2, 'n', 'e', 't', 't', 0x01, 0x04 };
    // "nett" + 2-byte copy -> "nettnett"
    private static final byte[] COPY_2_BODY = { 0x08, 0x03 << 2, 'n', 'e', 't', 't', 0x03 << 2 | 0x02, 0x04, 0x00 };
    private static final byte[] NETTY_BODY = { 0x05, 0x04 << 2, 'n', 'e', 't', 't', 'y' };

    static byte[] compressedStream(int checksum, byte[] body) {
        ByteBuf buf = Unpooled.buffer();
        buf.writeBytes(STREAM_IDENTIFIER);
        buf.writeByte(0x00).writeMediumLE(4 + body.length);
        buf.writeIntLE(checksum);
        buf.writeBytes(body);
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        buf.release();
        return bytes;
    }

    static int checksumOf(byte[] data) {
        return Snappy.calculateChecksum(Unpooled.wrappedBuffer(data));
    }

    private static void assertNettNett(EmbeddedChannel channel) {
        ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'n', 'e', 't', 't' });
        ByteBuf actual = channel.readInbound();
        assertEquals(expected, actual);
        assertNull(channel.readInbound());
        expected.release();
        actual.release();
    }

    @Test
    public void testCopyReferencesOutputFromEarlierRead() {
        byte[] stream = compressedStream(0, COPY_1_BODY);
        int split = stream.length - 2; // before copy
        assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(stream, 0, split)));
        assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(stream, split, stream.length - split)));
        assertNettNett(channel);
    }

    @ParameterizedTest
    @CsvSource({
            "1, 1", // 1-byte copy: after tag
            "2, 2", // 2-byte copy: after tag
            "2, 1"  // 2-byte copy: mid-offset
    })
    public void testCopyTagSplitFromOffsetBytes(int copyType, int bytesAfterSplit) {
        byte[] stream = compressedStream(0, copyType == 1 ? COPY_1_BODY : COPY_2_BODY);
        int split = stream.length - bytesAfterSplit;
        assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(stream, 0, split)));
        assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(stream, split, stream.length - split)));
        assertNettNett(channel);
    }

    @Test
    public void testValidChecksumOnSplitChunk() {
        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            byte[] stream = compressedStream(checksumOf(new byte[] { 'n', 'e', 't', 't', 'y' }), NETTY_BODY);
            int split = stream.length - 3; // mid-literal
            assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(stream, 0, split)));
            assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(stream, split, stream.length - split)));
            ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'y' });
            ByteBuf actual = channel.readInbound();
            assertEquals(expected, actual);
            expected.release();
            actual.release();
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    @Test
    public void testInvalidChecksumOnSplitChunk() {
        final EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            final byte[] stream = compressedStream(
                    checksumOf(new byte[] { 'n', 'e', 't', 't', 'y' }) + 1, NETTY_BODY);
            final int split = stream.length - 3; // mid-literal
            assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(stream, 0, split)));
            assertThrows(DecompressionException.class, new Executable() {
                @Override
                public void execute() {
                    channel.writeInbound(Unpooled.wrappedBuffer(stream, split, stream.length - split));
                }
            });
            assertNull(channel.readInbound());
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    private static ByteBuf emptyPreambleChunkStart(int checksum, int trailingBytes, int trailingBytesSent) {
        ByteBuf in = Unpooled.buffer();
        in.writeBytes(STREAM_IDENTIFIER);
        in.writeByte(0x00).writeMediumLE(4 + 1 + trailingBytes);
        in.writeIntLE(checksum);
        in.writeByte(0x00); // empty preamble
        in.writeZero(trailingBytesSent);
        return in;
    }

    @Test
    public void testEmptyPreambleWithValidChecksumIsEmitted() {
        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            ByteBuf in = emptyPreambleChunkStart(Snappy.calculateChecksum(Unpooled.EMPTY_BUFFER), 0, 0);
            assertTrue(channel.writeInbound(in));
            assertEquals(0, in.refCnt());
            ByteBuf empty = channel.readInbound();
            assertFalse(empty.isReadable());
            empty.release();

            byte[] netty = { 'n', 'e', 't', 't', 'y' };
            ByteBuf uncompressed = Unpooled.buffer();
            uncompressed.writeByte(0x01).writeMediumLE(4 + netty.length);
            uncompressed.writeIntLE(checksumOf(netty));
            uncompressed.writeBytes(netty);
            assertTrue(channel.writeInbound(uncompressed));
            ByteBuf expected = Unpooled.wrappedBuffer(netty);
            ByteBuf actual = channel.readInbound();
            assertEquals(expected, actual);
            expected.release();
            actual.release();
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    @Test
    public void testEmptyPreambleWithInvalidChecksumThrowsException() {
        final EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(true));
        try {
            final ByteBuf in = emptyPreambleChunkStart(Snappy.calculateChecksum(Unpooled.EMPTY_BUFFER) + 1, 0, 0);
            assertThrows(DecompressionException.class, new Executable() {
                @Override
                public void execute() {
                    channel.writeInbound(in);
                }
            });
            assertNull(channel.readInbound());
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    private static List<ByteBuf> writeHalfChunk(EmbeddedChannel channel, RecordingAllocator alloc) {
        byte[] stream = compressedStream(0, COPY_1_BODY);
        assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(stream, 0, stream.length - 2)));
        List<ByteBuf> partial = new ArrayList<ByteBuf>(alloc.allocated);
        assertFalse(partial.isEmpty());
        for (ByteBuf buf : partial) {
            assertEquals(1, buf.refCnt());
        }
        return partial;
    }

    private static void assertReleased(List<ByteBuf> buffers) {
        for (ByteBuf buf : buffers) {
            assertEquals(0, buf.refCnt());
        }
    }

    @Test
    public void testPartialOutputIsReleasedWhenHandlerIsRemoved() {
        RecordingAllocator alloc = new RecordingAllocator();
        SnappyFrameDecoder decoder = new SnappyFrameDecoder();
        EmbeddedChannel channel = new EmbeddedChannel(decoder);
        channel.config().setAllocator(alloc);
        try {
            List<ByteBuf> partial = writeHalfChunk(channel, alloc);
            channel.pipeline().remove(decoder);
            assertReleased(partial);
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    @Test
    public void testPartialOutputIsReleasedWhenChannelIsClosed() {
        RecordingAllocator alloc = new RecordingAllocator();
        EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder());
        channel.config().setAllocator(alloc);
        List<ByteBuf> partial = writeHalfChunk(channel, alloc);
        assertFalse(channel.finishAndReleaseAll());
        assertReleased(partial);
    }

    @Test
    public void testPartialOutputIsReleasedWhenDecodingFails() {
        RecordingAllocator alloc = new RecordingAllocator();
        final EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder());
        channel.config().setAllocator(alloc);
        try {
            List<ByteBuf> partial = writeHalfChunk(channel, alloc);
            // Invalid copy offset 5 (> 4 decoded).
            assertThrows(DecompressionException.class, new Executable() {
                @Override
                public void execute() {
                    channel.writeInbound(Unpooled.wrappedBuffer(new byte[] { 0x01, 0x05 }));
                }
            });
            assertReleased(partial);

            ByteBuf later = Unpooled.wrappedBuffer(new byte[] {
                    0x01, 0x09, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 'n', 'e', 't', 't', 'y'
            });
            assertFalse(channel.writeInbound(later));
            assertEquals(0, later.refCnt());
        } finally {
            assertFalse(channel.finishAndReleaseAll());
        }
    }

    static final class RecordingAllocator extends AbstractByteBufAllocator {
        final List<ByteBuf> allocated = new ArrayList<ByteBuf>();

        @Override
        protected ByteBuf newHeapBuffer(int initialCapacity, int maxCapacity) {
            ByteBuf buf = Unpooled.buffer(initialCapacity, maxCapacity);
            allocated.add(buf);
            return buf;
        }

        @Override
        protected ByteBuf newDirectBuffer(int initialCapacity, int maxCapacity) {
            ByteBuf buf = Unpooled.directBuffer(initialCapacity, maxCapacity);
            allocated.add(buf);
            return buf;
        }

        @Override
        public boolean isDirectBufferPooled() {
            return false;
        }
    }

    private static void assertInvalidChunkLength(boolean validateChecksums, byte chunkType, int chunkLength) {
        final EmbeddedChannel channel = new EmbeddedChannel(new SnappyFrameDecoder(validateChecksums));
        try {
            final ByteBuf in = channel.alloc().buffer(14 + chunkLength);

            // Snappy stream identifier chunk: type 0xff, 3-byte little-endian length 6, payload "sNaPpY".
            in.writeByte(0xff);
            in.writeMediumLE(6);
            in.writeByte('s');
            in.writeByte('N');
            in.writeByte('a');
            in.writeByte('P');
            in.writeByte('p');
            in.writeByte('Y');

            // Invalid data chunk header: caller-supplied type and too-short 3-byte little-endian length.
            in.writeByte(chunkType);
            in.writeMediumLE(chunkLength);
            in.writeZero(chunkLength);

            assertThrows(DecompressionException.class, new Executable() {
                @Override
                public void execute() {
                    channel.writeInbound(in);
                }
            });
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
