package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the RSET command, which forgets the pending
 * mail transaction (sender, recipients, and any collected
 * message data) but keeps the connection alive.
 *
 * @author Bo Zimmerman
 */
public class Rset extends Command
{
	public Rset()
	{
		super("RSET");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		state.resetTransaction();
		return new SMTPReply("250 Reset state"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-RSET"+SMTPState.CR+
				"214-    Resets the system."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
