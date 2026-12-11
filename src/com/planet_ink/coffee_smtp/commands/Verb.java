package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the VERB command, which reports that
 * verbose mode is unavailable.
 *
 * @author Bo Zimmerman
 */
public class Verb extends Command
{
	public Verb()
	{
		super("VERB");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("502 Verbose unavailable"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-VERB"+SMTPState.CR+
				"214-    Not implemented in this server."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
