package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the EXPN command, which declines to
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

	@Override
	public String getHelp()
	{
		return "214-EXPN <recipient>"+SMTPState.CR+
				"214-    Expand an address.  If the address indicates a mailing"+SMTPState.CR+
				"214-    list, return the contents of that list."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
