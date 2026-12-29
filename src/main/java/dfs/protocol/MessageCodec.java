package dfs.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 要求・応答とバイト列の変換。クライアントとサーバの両方がこのクラスを使い、項目の順番を揃える。
 *
 * <h2>メッセージ形式（decisions/ADR-003 を参照）</h2>
 * <pre>
 * 要求
 *   [プロトコル版 : 1 byte]
 *   [要求種別     : 1 byte]   1=OPEN, 2=CLOSE
 *   [パス         : 文字列]
 *   OPEN のとき  [アクセスモード : 1 byte]  1=READ_ONLY, 2=WRITE_ONLY, 3=READ_WRITE
 *   CLOSE のとき [取得時の保存版 : UUID][ファイル本体 : データ]
 *
 * 応答
 *   [プロトコル版 : 1 byte]
 *   [結果コード   : 1 byte]
 *   [メッセージ   : 文字列]
 *   [保存版の有無 : 1 byte][保存版 : UUID（ある場合）]
 *   [ファイル本体 : データ]   失敗時と CLOSE の応答では長さ0
 *
 * 文字列 = [バイト数 : int (4 byte)][UTF-8 のバイト列]
 * データ = [バイト数 : long (8 byte)][バイト列]
 * 整数はすべてビッグエンディアン（DataOutputStream の標準）。
 * </pre>
 *
 * <p>TCP は1回の read で1メッセージが揃うとは限らないため、長さを先に読み、
 * {@link DataInputStream#readFully} で指定長まで読み取る。途中で切れたら EOFException になる。</p>
 */
public final class MessageCodec {

    /** プロトコルの版。形式を変えたら上げる。 */
    public static final int PROTOCOL_VERSION = 2;
    /** 1ファイルの上限（クライアントはファイル全体をメモリにキャッシュするため）。 */
    public static final long MAX_FILE_SIZE = 16L * 1024 * 1024;
    /** パスやメッセージなど文字列の上限（バイト）。 */
    public static final int MAX_STRING_BYTES = 4096;

    private MessageCodec() {
    }

    // ================================================================ 要求

    public static void writeRequest(DataOutputStream out, Request request) throws IOException {
        out.writeByte(PROTOCOL_VERSION);
        out.writeByte(request.type().code());
        writeString(out, request.path());
        switch (request.type()) {
            case OPEN -> out.writeByte(request.mode().code());
            case CLOSE -> {
                writeVersion(out, request.expectedVersion());
                writeData(out, request.data());
            }
        }
        out.flush();
    }

    /**
     * 要求を1件読む。形式が不正なら {@link ProtocolException}（応答に使う結果コード付き）。
     */
    public static Request readRequest(DataInputStream in) throws IOException {
        readVersion(in);
        int typeCode = in.readUnsignedByte();
        RequestType type = RequestType.fromCode(typeCode);
        if (type == null) {
            throw new ProtocolException(ResultCode.INVALID_REQUEST, "unknown request type: " + typeCode);
        }
        String path = readString(in);
        return switch (type) {
            case OPEN -> {
                int modeCode = in.readUnsignedByte();
                AccessMode mode = AccessMode.fromCode(modeCode);
                if (mode == null) {
                    throw new ProtocolException(ResultCode.INVALID_MODE, "unknown access mode: " + modeCode);
                }
                yield Request.open(path, mode);
            }
            case CLOSE -> Request.close(path, readFileVersion(in), readData(in));
        };
    }

    // ================================================================ 応答

    public static void writeResponse(DataOutputStream out, Response response) throws IOException {
        out.writeByte(PROTOCOL_VERSION);
        out.writeByte(response.code().code());
        writeString(out, shorten(response.message()));
        UUID version = response.version();
        out.writeBoolean(version != null);
        if (version != null) {
            writeVersion(out, version);
        }
        writeData(out, response.data());
        out.flush();
    }

    public static Response readResponse(DataInputStream in) throws IOException {
        readVersion(in);
        int resultCode = in.readUnsignedByte();
        ResultCode code = ResultCode.fromCode(resultCode);
        if (code == null) {
            throw new ProtocolException(ResultCode.INVALID_REQUEST, "unknown result code: " + resultCode);
        }
        String message = readString(in);
        UUID version = in.readBoolean() ? readFileVersion(in) : null;
        byte[] data = readData(in);
        return new Response(code, message, data, version);
    }

    // ================================================================ 部品

    private static void writeVersion(DataOutputStream out, UUID version) throws IOException {
        out.writeLong(version.getMostSignificantBits());
        out.writeLong(version.getLeastSignificantBits());
    }

    private static UUID readFileVersion(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void readVersion(DataInputStream in) throws IOException {
        int version = in.readUnsignedByte();
        if (version != PROTOCOL_VERSION) {
            throw new ProtocolException(ResultCode.UNSUPPORTED_VERSION,
                    "unsupported protocol version: " + version);
        }
    }

    static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES) {
            throw new ProtocolException(ResultCode.INVALID_REQUEST, "string too long: " + bytes.length + " bytes");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES) {
            throw new ProtocolException(ResultCode.INVALID_REQUEST, "invalid string length: " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static void writeData(DataOutputStream out, byte[] data) throws IOException {
        if (data.length > MAX_FILE_SIZE) {
            throw new ProtocolException(ResultCode.FILE_TOO_LARGE, "file too large: " + data.length + " bytes");
        }
        out.writeLong(data.length);
        out.write(data);
    }

    /**
     * 長さ付きデータを読む。長さは配列を確保する前に検証する（負数・上限超過）。
     * 長さ0は空ファイル。指定長に届く前に切断されたら EOFException（空ファイルとは区別される）。
     */
    static byte[] readData(DataInputStream in) throws IOException {
        long length = in.readLong();
        if (length < 0) {
            throw new ProtocolException(ResultCode.INVALID_REQUEST, "negative data length: " + length);
        }
        if (length > MAX_FILE_SIZE) {
            throw new ProtocolException(ResultCode.FILE_TOO_LARGE,
                    "file too large: " + length + " bytes (max " + MAX_FILE_SIZE + ")");
        }
        byte[] data = new byte[(int) length];
        in.readFully(data);
        return data;
    }

    /** メッセージは UTF-8 で最大4バイト/文字なので、上限に収まるよう文字数で切る。 */
    private static String shorten(String message) {
        int maxChars = MAX_STRING_BYTES / 4;
        return message.length() > maxChars ? message.substring(0, maxChars) : message;
    }
}
