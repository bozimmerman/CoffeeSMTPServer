package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the QUIT command: answers and orders the
 * session loop to close the connection.
 *
 * @author Bo Zimmerman
 */
public class Quit extends Command
{
	public Quit()
	{
		super("QUIT");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		return new SMTPReply("221 "+state.domainName()+" closing connection"+SMTPState.CR, true);
	}

	@Override
	public String getHelp()
	{
		return "214-QUIT"+SMTPState.CR+
				"214-    Exit SMTP."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
