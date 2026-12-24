package com.izarooni.wkem.packet.codec;

import com.izarooni.wkem.packet.accessor.EndianReader;
import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.filter.codec.CumulativeProtocolDecoder;
import org.apache.mina.filter.codec.ProtocolDecoderOutput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author izarooni
 */
public class GameDecoder extends CumulativeProtocolDecoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameDecoder.class);
    private static final int LengthDefinitionSize = 2;
    private static final int HeaderSize = 6;

    /**
     * TCP is a stream: a single read may contain part of a packet or several packets. Returning false leaves the
     * unread bytes in the session's buffer until more data arrives; returning true asks to be called again.
     */
    @Override
    protected boolean doDecode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) {
        if (in.remaining() < LengthDefinitionSize) {
            return false;
        }
        // length of the entire packet, including these 2 bytes [00427480]
        int start = in.position();
        int length = (in.get(start) & 0xFF) | ((in.get(start + 1) & 0xFF) << 8);
        if (length < LengthDefinitionSize + HeaderSize) {
            // there's no way to find where the next packet begins
            LOGGER.warn("invalid packet length {} from {}", length, session.getRemoteAddress());
            in.position(in.limit());
            session.closeNow();
            return false;
        }
        if (in.remaining() < length) {
            return false;
        }
        in.skip(LengthDefinitionSize);

        byte[] packet = new byte[length - LengthDefinitionSize];
        // read data that doesn't need decrypting
        in.get(packet, 0, HeaderSize);

        // read packet body (data that needs to be decrypted)
        byte[] body = new byte[packet.length - HeaderSize];
        in.get(body, 0, body.length);
        // decrypt packet
        AES.decrypt(body);
        // merge body into the packet and done!
        System.arraycopy(body, 0, packet, HeaderSize, body.length);
        out.write(new EndianReader(packet));
        return true;
    }
}
