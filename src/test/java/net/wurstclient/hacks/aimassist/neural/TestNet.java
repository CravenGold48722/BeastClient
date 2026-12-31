/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks.aimassist.neural;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * The net that the tests of the learning code run on: champion v7, 64 wide, a
 * copy that never changes. They used the shipped net, so every newly trained
 * one was new luck for limits like "after 400 fights not 3 points worse", and
 * good nets weren't shipped because of it (2026-10-26 to 11-03). Whether the
 * shipped net is any good is NeuralPolicyTest's question.
 */
final class TestNet
{
	private static final String RESOURCE = "/neural/learning_test_net.bin";
	
	private final int[] sizes;
	private final float[] params;
	
	private TestNet(int[] sizes, float[] params)
	{
		this.sizes = sizes;
		this.params = params;
	}
	
	static TestNet get()
	{
		try(InputStream in = TestNet.class.getResourceAsStream(RESOURCE))
		{
			if(in != null)
			{
				NeuralNet net = NeuralNet.read(in);
				return new TestNet(net.getSizes(), net.getParams());
			}
			
		}catch(IOException e)
		{
			// (its inputs or outputs changed since: the shipped net has to
			// fit them, ShippedNetFitsTest)
			System.out.println(RESOURCE + " doesn't fit any more, the shipped"
				+ " net is used instead - copy that one over it: " + e);
		}
		
		NeuralPolicy shipped = NeuralPolicy.get();
		if(shipped == null)
			throw new UncheckedIOException(
				new IOException("couldn't load " + NeuralPolicy.RESOURCE));
		return new TestNet(shipped.getSizes(), shipped.getParams());
	}
	
	int[] getSizes()
	{
		return sizes.clone();
	}
	
	/** A copy, like NeuralPolicy's. */
	float[] getParams()
	{
		return params.clone();
	}
}
