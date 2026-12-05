/*
 * Copyright 2025 The Netty Project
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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class SnappyDecompressorTest extends AbstractDecompressorTest {
    @Override
    protected ChannelHandler createCompressor() {
        return new SnappyFrameEncoder();
    }

    @Override
    protected Decompressor.AbstractDecompressorBuilder createDecompressor() {
        return SnappyFrameDecompressor.builder();
    }

    @ParameterizedTest
    @CsvSource({
            "false, 0", "false, 1", "false, 2", "false, 3", "false, 4",
            "true, 0", "true, 1", "true, 2", "true, 3", "true, 4"
    })
    public void testCompressedDataWithTooShortChunkLengthThrowsException(
            boolean validateChecksums, int chunkLength) throws Exception {
        assertInvalidChunkLength(validateChecksums, (byte) 0x00, chunkLength);
    }

    @ParameterizedTest
    @CsvSource({
            "false, 0", "false, 1", "false, 2", "false, 3",
            "true, 0", "true, 1", "true, 2", "true, 3"
    })
    public void testUncompressedDataWithTooShortChunkLengthThrowsException(
            boolean validateChecksums, int chunkLength) throws Exception {
        assertInvalidChunkLength(validateChecksums, (byte) 0x01, chunkLength);
    }

    @Test
    public void testInvalidChecksumThrowsException() throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder()
                .validateChecksums(true).build(ByteBufAllocator.DEFAULT)) {
            ByteBuf in = uncompressedDataWithChecksum(0, 0, 0, 0);

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class, () -> decompressor.addInput(in));
        }
    }

    @Test
    public void testValidChecksumProducesOutput() throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder()
                .validateChecksums(true).build(ByteBufAllocator.DEFAULT)) {
            ByteBuf in = uncompressedDataWithChecksum(0x6f, -0x68, 0x2e, -0x47);

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            decompressor.addInput(in);
            assertEquals(Decompressor.Status.NEED_OUTPUT, decompressor.status());

            ByteBuf expected = Unpooled.wrappedBuffer(new byte[] { 'n', 'e', 't', 't', 'y' });
            ByteBuf actual = decompressor.takeOutput();
            try {
                assertEquals(expected, actual);
            } finally {
                expected.release();
                actual.release();
            }

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            decompressor.endOfInput();
            assertEquals(Decompressor.Status.COMPLETE, decompressor.status());
        }
    }

    @Test
    public void testOversizedLiteralFailsBeforeChunkIsComplete() throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder().build(ByteBufAllocator.DEFAULT)) {
            ByteBuf in = Unpooled.buffer();
            in.writeBytes(new byte[] { (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y' });
            in.writeByte(0x00).writeMediumLE(1 << 20); // 1 MiB chunk, truncated
            in.writeIntLE(0); // checksum
            in.writeByte(0x05); // preamble
            in.writeByte(62 << 2).writeMediumLE(1 << 17); // 128 KiB literal (> 64 KiB)

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class, () -> decompressor.addInput(in));
        }
    }

    @Test
    public void testCompressedDataEndingAfterTagThrowsException() throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder().build(ByteBufAllocator.DEFAULT)) {
            ByteBuf in = Unpooled.wrappedBuffer(new byte[] {
                    (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y',
                    0x00, 0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x05, 0x04 << 2 // ends after tag
            });

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class, () -> decompressor.addInput(in));
        }
    }

    @Test
    public void testEndOfInputWithPartialCompressedDataThrowsException() throws Exception {
        assertTruncated(Unpooled.wrappedBuffer(new byte[] {
                (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y',
                0x00, 0x0B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x05, 0x04 << 2, 'n', 'e', 't', 't'
        }));
    }

    @Test
    public void testEndOfInputWithPartialFrameHeaderThrowsException() throws Exception {
        assertTruncated(Unpooled.wrappedBuffer(new byte[] { (byte) 0xff, 0x06 }));
    }

    @Test
    public void testEndOfInputWithPartialStreamIdentifierThrowsException() throws Exception {
        assertTruncated(Unpooled.wrappedBuffer(new byte[] { (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N' }));
    }

    @Test
    public void testEndOfInputWithPartialUncompressedDataThrowsException() throws Exception {
        assertTruncated(Unpooled.wrappedBuffer(new byte[] {
                (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y',
                0x01, 0x09, 0x00, 0x00, 0x00, 0x00
        }));
    }

    @Test
    public void testEndOfInputWithPartialSkippableChunkThrowsException() throws Exception {
        assertTruncated(Unpooled.wrappedBuffer(new byte[] {
                (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y',
                (byte) 0x81, 0x05, 0x00, 0x00, 'n', 'e'
        }));
    }

    private static final byte[] NETTY = { 'n', 'e', 't', 't', 'y' };

    private static Decompressor validatingDecompressor(ByteBufAllocator alloc) {
        return SnappyFrameDecompressor.builder().validateChecksums(true).build(alloc);
    }

    private static void assertOutput(Decompressor decompressor, byte[] expectedBytes) {
        assertEquals(Decompressor.Status.NEED_OUTPUT, decompressor.status());
        ByteBuf expected = Unpooled.wrappedBuffer(expectedBytes);
        ByteBuf actual = decompressor.takeOutput();
        try {
            assertEquals(expected, actual);
        } finally {
            expected.release();
            actual.release();
        }
        assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
    }

    private static void addInput(Decompressor decompressor, byte[] bytes, int offset, int length) {
        assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
        decompressor.addInput(Unpooled.wrappedBuffer(bytes, offset, length));
    }

    @Test
    public void testCopyReferencesOutputFromEarlierInput() throws Exception {
        byte[] nettnett = { 'n', 'e', 't', 't', 'n', 'e', 't', 't' };
        byte[] stream = SnappyFrameDecoderTest.compressedStream(SnappyFrameDecoderTest.checksumOf(nettnett),
                new byte[] { 0x08, 0x03 << 2, 'n', 'e', 't', 't', 0x01, 0x04 });
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            int split = stream.length - 2; // before copy
            addInput(decompressor, stream, 0, split);
            addInput(decompressor, stream, split, stream.length - split);
            assertOutput(decompressor, nettnett);
            decompressor.endOfInput();
            assertEquals(Decompressor.Status.COMPLETE, decompressor.status());
        }
    }

    private static byte[] nettyStream(int checksum) {
        return SnappyFrameDecoderTest.compressedStream(checksum,
                new byte[] { 0x05, 0x04 << 2, 'n', 'e', 't', 't', 'y' });
    }

    @Test
    public void testValidChecksumOnSplitChunk() throws Exception {
        byte[] stream = nettyStream(SnappyFrameDecoderTest.checksumOf(NETTY));
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            int split = stream.length - 3; // mid-literal
            addInput(decompressor, stream, 0, split);
            addInput(decompressor, stream, split, stream.length - split);
            assertOutput(decompressor, NETTY);
            decompressor.endOfInput();
            assertEquals(Decompressor.Status.COMPLETE, decompressor.status());
        }
    }

    @Test
    public void testInvalidChecksumOnSplitChunk() throws Exception {
        final byte[] stream = nettyStream(SnappyFrameDecoderTest.checksumOf(NETTY) + 1);
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            final int split = stream.length - 3; // mid-literal
            addInput(decompressor, stream, 0, split);
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class,
                    () -> decompressor.addInput(Unpooled.wrappedBuffer(stream, split, stream.length - split)));
        }
    }

    private static byte[] emptyPreambleChunkStart(int checksum, int trailingBytes, int trailingBytesSent) {
        ByteBuf in = Unpooled.buffer();
        in.writeBytes(new byte[] { (byte) 0xff, 0x06, 0x00, 0x00, 's', 'N', 'a', 'P', 'p', 'Y' });
        in.writeByte(0x00).writeMediumLE(4 + 1 + trailingBytes);
        in.writeIntLE(checksum);
        in.writeByte(0x00); // empty preamble
        in.writeZero(trailingBytesSent);
        byte[] bytes = new byte[in.readableBytes()];
        in.readBytes(bytes);
        in.release();
        return bytes;
    }

    @Test
    public void testEmptyPreambleWithValidChecksumIsEmitted() throws Exception {
        byte[] start = emptyPreambleChunkStart(Snappy.calculateChecksum(Unpooled.EMPTY_BUFFER), 0, 0);
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            addInput(decompressor, start, 0, start.length);
            assertOutput(decompressor, new byte[0]);

            ByteBuf uncompressed = Unpooled.buffer();
            uncompressed.writeByte(0x01).writeMediumLE(4 + NETTY.length);
            uncompressed.writeIntLE(SnappyFrameDecoderTest.checksumOf(NETTY));
            uncompressed.writeBytes(NETTY);
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            decompressor.addInput(uncompressed);
            assertOutput(decompressor, NETTY);

            decompressor.endOfInput();
            assertEquals(Decompressor.Status.COMPLETE, decompressor.status());
        }
    }

    @Test
    public void testEmptyPreambleWithTrailingBytesThrowsException() throws Exception {
        final byte[] start = emptyPreambleChunkStart(Snappy.calculateChecksum(Unpooled.EMPTY_BUFFER), 1000, 3);
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class,
                    () -> decompressor.addInput(Unpooled.wrappedBuffer(start)));
        }
    }

    @Test
    public void testEmptyPreambleWithInvalidChecksumThrowsException() throws Exception {
        final byte[] start = emptyPreambleChunkStart(Snappy.calculateChecksum(Unpooled.EMPTY_BUFFER) + 1, 0, 0);
        try (Decompressor decompressor = validatingDecompressor(ByteBufAllocator.DEFAULT)) {
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class,
                    () -> decompressor.addInput(Unpooled.wrappedBuffer(start)));
        }
    }

    @Test
    public void testTruncatedPreambleThrowsException() throws Exception {
        final byte[] stream = SnappyFrameDecoderTest.compressedStream(0, new byte[] { (byte) 0x80 });
        try (Decompressor decompressor = SnappyFrameDecompressor.builder().build(ByteBufAllocator.DEFAULT)) {
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class,
                    () -> decompressor.addInput(Unpooled.wrappedBuffer(stream)));
        }
    }

    @Test
    public void testCopyExceedingOutputLimitThrowsDecompressionException() throws Exception {
        ByteBuf body = Unpooled.buffer();
        body.writeByte(0x04);
        body.writeByte(0x03 << 2).writeBytes(new byte[] { 'a', 'a', 'a', 'a' });
        for (int i = 0; i < 1024; i++) {
            body.writeByte(63 << 2 | 0x02).writeShortLE(1);
        }
        byte[] bodyBytes = new byte[body.readableBytes()];
        body.readBytes(bodyBytes);
        body.release();
        final byte[] stream = SnappyFrameDecoderTest.compressedStream(0, bodyBytes);

        SnappyFrameDecoderTest.RecordingAllocator alloc = new SnappyFrameDecoderTest.RecordingAllocator();
        try (Decompressor decompressor = SnappyFrameDecompressor.builder().build(alloc)) {
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class,
                    () -> decompressor.addInput(Unpooled.wrappedBuffer(stream)));
            for (ByteBuf buf : alloc.allocated) {
                assertEquals(0, buf.refCnt());
            }
        }
    }

    @Test
    public void testCloseMidCompressedChunkReleasesPartialOutput() throws Exception {
        SnappyFrameDecoderTest.RecordingAllocator alloc = new SnappyFrameDecoderTest.RecordingAllocator();
        byte[] stream = SnappyFrameDecoderTest.compressedStream(0,
                new byte[] { 0x08, 0x03 << 2, 'n', 'e', 't', 't', 0x01, 0x04 });
        Decompressor decompressor = validatingDecompressor(alloc);
        addInput(decompressor, stream, 0, stream.length - 2);
        assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
        assertFalse(alloc.allocated.isEmpty());
        decompressor.close();
        for (ByteBuf buf : alloc.allocated) {
            assertEquals(0, buf.refCnt());
        }
    }

    private static void assertInvalidChunkLength(boolean validateChecksums, byte chunkType, int chunkLength)
            throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder()
                .validateChecksums(validateChecksums).build(ByteBufAllocator.DEFAULT)) {
            final ByteBuf in = ByteBufAllocator.DEFAULT.buffer(14 + chunkLength);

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

            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class, () -> decompressor.addInput(in));
        }
    }

    private static ByteBuf uncompressedDataWithChecksum(int checksumByte1, int checksumByte2,
            int checksumByte3, int checksumByte4) {
        ByteBuf in = ByteBufAllocator.DEFAULT.buffer(23);
        in.writeByte(0xff);
        in.writeMediumLE(6);
        in.writeByte('s');
        in.writeByte('N');
        in.writeByte('a');
        in.writeByte('P');
        in.writeByte('p');
        in.writeByte('Y');
        in.writeByte(0x01);
        in.writeMediumLE(9);
        in.writeByte(checksumByte1);
        in.writeByte(checksumByte2);
        in.writeByte(checksumByte3);
        in.writeByte(checksumByte4);
        in.writeByte('n');
        in.writeByte('e');
        in.writeByte('t');
        in.writeByte('t');
        in.writeByte('y');
        return in;
    }

    private static void assertTruncated(ByteBuf in) throws Exception {
        try (Decompressor decompressor = SnappyFrameDecompressor.builder().build(ByteBufAllocator.DEFAULT)) {
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            decompressor.addInput(in);
            assertEquals(Decompressor.Status.NEED_INPUT, decompressor.status());
            assertThrows(DecompressionException.class, decompressor::endOfInput);
        }
    }
}
