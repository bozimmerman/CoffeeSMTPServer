package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the NOOP command: acknowledges, and does nothing else.
 *
 * @author Bo Zimmerman
 */
public class Noop extends Command
{
	public Noop()
	{
		super("NOOP");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("250 OK"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-NOOP"+SMTPState.CR+
				"214-    Do nothing."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
