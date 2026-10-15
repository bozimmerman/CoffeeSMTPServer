package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the EXPN command, which politely declines to
 * expand mailing lists.
 *
 * @author Bo Zimmerman
 */
public class Expn extends Command
{
	public Expn()
	{
		super("EXPN");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("502 Sorry, we don't allow mailing lists"+SMTPState.CR, false);
	}
}
