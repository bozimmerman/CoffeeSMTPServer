package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the ETRN command, which reports that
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

	@Override
	public String getHelp()
	{
		return "214-ETRN [ <hostname> | @<domain> | #<queuename> ]"+SMTPState.CR+
				"214-    Not implemented in this server."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
