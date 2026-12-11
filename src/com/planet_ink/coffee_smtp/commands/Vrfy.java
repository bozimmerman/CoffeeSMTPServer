package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the VRFY command, which declines to
 * verify addresses directly, pointing instead at the RCPT
 * attempt, which reports the same thing.
 *
 * @author Bo Zimmerman
 */
public class Vrfy extends Command
{
	public Vrfy()
	{
		super("VRFY");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("252 Cannot VRFY user; try RCPT to attempt delivery (or try finger)"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-VRFY <recipient>"+SMTPState.CR+
				"214-    Verify an address.  If you want to see what it aliases"+SMTPState.CR+
				"214-    to, use EXPN instead."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
