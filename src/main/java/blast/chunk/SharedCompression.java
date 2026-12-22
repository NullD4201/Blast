package blast.chunk;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.util.AttributeKey;

/**
 * 같은 청크 패킷을 받는 연결끼리 압축 결과를 공유한다.
 *
 * <p>압축하기 직전의 바이트가 처음 압축한 내용과 정확히 같을 때만 재사용한다. 따라서 중간에 다른 처리기가 연결별로
 * 내용을 바꾸더라도(ViaVersion 등) 잘못된 데이터가 전송되지 않는다.
 */
public final class SharedCompression {
    /** 인코더가 방금 내보낸 패킷의 공유 정보. 같은 이벤트 루프에서 바로 뒤의 압축기가 꺼내 쓴다. */
    public static final AttributeKey<SharedCompression> PENDING = AttributeKey.valueOf("blast_shared_compression");

    private record Result(byte[] raw, byte[] compressed) {}

    private volatile Result result;

    /** 압축 결과를 재사용할 수 있으면 {@code out} 에 쓰고 {@code in} 을 소비한다. */
    public boolean tryWrite(final ByteBuf in, final ByteBuf out) {
        final Result result = this.result;
        if (result == null || result.raw.length != in.readableBytes()
            || !ByteBufUtil.equals(Unpooled.wrappedBuffer(result.raw), 0, in, in.readerIndex(), result.raw.length)) {
            return false;
        }
        out.writeBytes(result.compressed);
        in.skipBytes(in.readableBytes());
        ChunkPacketCache.COMPRESSIONS_SAVED.increment();
        return true;
    }

    /** 처음 압축한 결과를 보관한다. */
    public void store(final ByteBuf in, final int inStart, final int inLength, final ByteBuf out, final int outStart) {
        if (this.result == null) {
            this.result = new Result(
                ByteBufUtil.getBytes(in, inStart, inLength, true),
                ByteBufUtil.getBytes(out, outStart, out.writerIndex() - outStart, true)
            );
        }
    }
}
