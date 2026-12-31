/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.commands;

import java.util.List;

import net.wurstclient.command.CmdError;
import net.wurstclient.command.CmdException;
import net.wurstclient.command.CmdSyntaxError;
import net.wurstclient.command.Command;
import net.wurstclient.hacks.AntiHideHack;
import net.wurstclient.util.ChatUtils;

public final class AntiHideCmd extends Command
{
	public AntiHideCmd()
	{
		super("antihide",
			"Lists the players around you who are in /hide: the name the"
				+ " server shows and the real one.\n"
				+ "For players it can't tell, it shows what is known.",
			".antihide");
	}
	
	@Override
	public void call(String[] args) throws CmdException
	{
		if(args.length != 0)
			throw new CmdSyntaxError();
		
		AntiHideHack antiHide = WURST.getHax().antiHideHack;
		if(!antiHide.isEnabled())
			throw new CmdError("Turn on AntiHide first.");
		
		List<String> lines = antiHide.describeNearby();
		if(lines.isEmpty())
			ChatUtils.message("Nobody around you is hidden.");
		else
			lines.forEach(ChatUtils::message);
	}
}
