/*
 * Copyright (c) 2014-2027 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A widened net plays exactly like the one it was made from. */
public final class WidenTest
{
	@Test
	public void widenedNetComputesTheSame()
	{
		// an older observation (10 inputs fewer), half as wide
		int[] from = {NeuralObservation.SIZE - 10, 32, 32,
			NeuralAction.OUTPUTS - NeuralAction.MEMORY};
		int[] to = {NeuralObservation.SIZE, 64, 64, NeuralAction.OUTPUTS};
		Random random = new Random(3);
		float[] p = new float[NeuralNet.paramCount(from)];
		for(int i = 0; i < p.length; i++)
			p[i] = (float)random.nextGaussian() * 0.3F;
		NeuralNet small = new NeuralNet(from, p);
		// the old net sees the first inputs; the new ones it never had
		// must not change a thing
		NeuralNet wide =
			new NeuralNet(to, NeuralNet.widen(from, to, p, random));
		for(int k = 0; k < 50; k++)
		{
			float[] x = new float[NeuralObservation.SIZE];
			for(int i = 0; i < x.length; i++)
				x[i] = (float)random.nextGaussian();
			float[] old = java.util.Arrays.copyOf(x, from[0]);
			// the new memory outputs only add on
			assertArrayEquals(small.forward(old).clone(),
				java.util.Arrays.copyOf(wide.forward(x), from[3]), 1e-4F);
		}
	}
	
	/** A copy of a player, saved before a widen, still loads after it. */
	@Test
	public void onlyWiderNetsFit()
	{
		NeuralNet net = net(8);
		assertSame(net, net.widenedTo(sizes(8)));
		assertArrayEquals(sizes(12), net.widenedTo(sizes(12)).getSizes());
		assertNull(net.widenedTo(sizes(6)));
		assertNull(net.widenedTo(
			new int[]{NeuralObservation.SIZE, 8, NeuralAction.OUTPUTS}));
	}
	
	/** Everything the trainer goes on from is widened, nothing left behind. */
	@Test
	public void widensEveryFile(@TempDir Path folder) throws Exception
	{
		Path trainer = Files.createDirectory(folder.resolve("trainer"));
		Path asset = folder.resolve("shipped.bin");
		int[] from = sizes(8), to = sizes(12);
		float[] p = net(8).getParams();
		NeuralTrainer.save(p, from, asset);
		NeuralTrainer.save(p, from, trainer.resolve("pinned.bin"));
		NeuralTrainer.save(p, from, checkpoint(trainer, p));
		ContinuousTrainer.writeHall(trainer.resolve("hall.bin"), List.of(p, p),
			from);
		Path learned = folder.resolve("aimassist_learned.bin");
		ContinuousTrainer.writeChampion(learned,
			new ContinuousTrainer.Champion(p, 7), from, Arrays.hashCode(p));
		
		ContinuousTrainer.widen(
			new String[]{"widen", folder.toString(), asset.toString(), "12"});
		
		float[] base = read(asset);
		read(trainer.resolve("pinned.bin"));
		read(checkpoint(trainer, base));
		assertEquals(2,
			ContinuousTrainer.readHall(trainer.resolve("hall.bin"), to).size());
		assertEquals(7, ContinuousTrainer
			.readChampion(learned, to, Arrays.hashCode(base)).version());
	}
	
	private static int[] sizes(int width)
	{
		return new int[]{NeuralObservation.SIZE, width, width,
			NeuralAction.OUTPUTS};
	}
	
	private static NeuralNet net(int width)
	{
		Random random = new Random(width);
		float[] p = new float[NeuralNet.paramCount(sizes(width))];
		for(int i = 0; i < p.length; i++)
			p[i] = (float)random.nextGaussian() * 0.3F;
		return new NeuralNet(sizes(width), p);
	}
	
	private static Path checkpoint(Path trainer, float[] base)
	{
		return trainer.resolve("checkpoint_"
			+ Integer.toHexString(Arrays.hashCode(base)) + ".bin");
	}
	
	/** The weights of a net that has to be 12 wide by now. */
	private static float[] read(Path file) throws IOException
	{
		try(InputStream in = Files.newInputStream(file))
		{
			NeuralNet net = NeuralNet.read(in);
			assertArrayEquals(sizes(12), net.getSizes(), file.toString());
			return net.getParams();
		}
	}
}
