package atm.persistence;

import atm.domain.BankState;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.Optional;
import static java.nio.file.StandardOpenOption.*;

/** 单进程独占目录；先写临时文件并 force，再原子替换正式快照。 */
public final class FileStateStore implements StateStore {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final Path directory;
    private final Path snapshot;
    private final FileChannel lockChannel;
    private final FileLock lock;

    public FileStateStore(Path directory) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        Files.createDirectories(this.directory);
        snapshot = this.directory.resolve("atm.snapshot");
        lockChannel = FileChannel.open(this.directory.resolve("atm.lock"), CREATE, WRITE);
        FileLock acquired;
        try {
            acquired = lockChannel.tryLock();
            if (acquired == null) throw new IOException("数据目录正在被另一个 ATM 实例使用");
        } catch (IOException | OverlappingFileLockException e) {
            lockChannel.close();
            throw new IOException("无法独占数据目录，请关闭其他实例或选择 --data 目录", e);
        }
        lock = acquired;
    }

    @Override public Optional<BankState> load() throws IOException {
        if (!Files.exists(snapshot)) return Optional.empty();
        if (Files.size(snapshot) > MAX_BYTES) throw new IOException("快照超过 32 MiB，停止加载");
        return Optional.of(StateCodec.decode(Files.readAllBytes(snapshot)));
    }

    @Override public void save(BankState state) throws IOException {
        byte[] encoded = StateCodec.encode(state);
        if (encoded.length > MAX_BYTES) throw new IOException("快照超过 32 MiB，拒绝保存");
        Path temp = Files.createTempFile(directory, "atm-", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel file = FileChannel.open(temp, WRITE, TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(encoded);
                while (buffer.hasRemaining()) file.write(buffer);
                file.force(true);
            }
            // 不支持原子替换时显式失败，不退化成可能撕裂的普通覆盖。
            Files.move(temp, snapshot, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
        } finally { if (!moved) Files.deleteIfExists(temp); }
    }
    @Override public void close() throws IOException {
        try { if (lock.isValid()) lock.release(); }
        finally { lockChannel.close(); }
    }
}
