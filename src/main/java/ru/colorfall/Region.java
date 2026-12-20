package ru.colorfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Цилиндр радиусом 20 вокруг игрока: от самого дна (кроме бедрока) до высоты 300.
 * Хранит всё, что убрал, чтобы потом вернуть один в один.
 */
final class Region {
	static final int RADIUS = 20;
	static final int MAX_Y = 300;
	private static final int SIDE = RADIUS * 2 + 1;
	private static final int TOTAL_COLUMNS = SIDE * SIDE;

	/** NOTIFY_LISTENERS (2) | FORCE_STATE (16) | SKIP_DROPS (32): без каскадных обновлений и дропа. */
	private static final int REMOVE_FLAGS = 2 | 16 | 32;
	/** NOTIFY_LISTENERS (2) | FORCE_STATE (16). */
	private static final int RESTORE_FLAGS = 2 | 16;

	final ServerLevel level;
	final int centerX;
	final int centerZ;
	private final int minY;
	private final int maxY;

	private long[] positions = new long[1 << 15];
	private BlockState[] states = new BlockState[1 << 15];
	private int count;

	private int column;
	private int y;
	private int restoreIndex;

	Region(ServerLevel level, int centerX, int centerZ) {
		this.level = level;
		this.centerX = centerX;
		this.centerZ = centerZ;
		int bottom = level.dimensionType().minY();
		int top = bottom + level.dimensionType().height() - 1;
		this.minY = bottom;
		this.maxY = Math.min(MAX_Y, top);
		this.y = this.maxY;
	}

	boolean contains(double x, double z, double margin) {
		double dx = x - (centerX + 0.5);
		double dz = z - (centerZ + 0.5);
		double r = RADIUS + margin;
		return dx * dx + dz * dz <= r * r;
	}

	/**
	 * Убирает блоки. budget[0] — сколько позиций ещё можно просмотреть за этот тик,
	 * budget[1] — сколько блоков ещё можно убрать. Возвращает true, когда область закончилась.
	 */
	boolean removeStep(GameColor keepColor, int[] budget) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		while (column < TOTAL_COLUMNS) {
			int dx = column / SIDE - RADIUS;
			int dz = column % SIDE - RADIUS;
			int x = centerX + dx;
			int z = centerZ + dz;
			if (dx * dx + dz * dz > RADIUS * RADIUS || !level.hasChunk(x >> 4, z >> 4)) {
				column++;
				y = maxY;
				continue;
			}
			while (y >= minY) {
				pos.set(x, y, z);
				BlockState state = level.getBlockState(pos);
				budget[0]--;
				if (!state.isAir()
					&& !state.is(Blocks.BEDROCK)
					&& !state.hasBlockEntity()
					&& !keepColor.matches(state.getBlock())) {
					store(pos.asLong(), state);
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), REMOVE_FLAGS);
					budget[1]--;
				}
				y--;
				if (budget[0] <= 0 || budget[1] <= 0) {
					return false;
				}
			}
			column++;
			y = maxY;
		}
		return true;
	}

	/** Возвращает блоки. budget[0] — сколько блоков можно вернуть за этот тик. true — всё вернули. */
	boolean restoreStep(int[] budget) {
		while (restoreIndex < count) {
			if (budget[0] <= 0) {
				return false;
			}
			BlockPos pos = BlockPos.of(positions[restoreIndex]);
			level.setBlock(pos, states[restoreIndex], RESTORE_FLAGS);
			states[restoreIndex] = null;
			restoreIndex++;
			budget[0]--;
		}
		return true;
	}

	void restoreAll() {
		restoreStep(new int[] {Integer.MAX_VALUE});
	}

	private void store(long pos, BlockState state) {
		if (count == positions.length) {
			int n = count * 2;
			positions = java.util.Arrays.copyOf(positions, n);
			states = java.util.Arrays.copyOf(states, n);
		}
		positions[count] = pos;
		states[count] = state;
		count++;
	}
}
