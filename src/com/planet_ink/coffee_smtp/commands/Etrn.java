package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the ETRN command, which politely reports that
 * remote message queue starting is not implemented in this
 * server.
 *
 * @author Bo Zimmerman
 */
public class Etrn extends Command
{
	public Etrn()
	{
		super("ETRN");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("502 ETRN not implemented"+SMTPState.CR, false);
	}
}
