package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the HELO command: records the client's announced
 * domain, unless the client has already announced one, and
 * returns the servers greeting.
 *
 * @author Bo Zimmerman
 */
public class Helo extends Command
{
	public Helo()
	{
		super("HELO");
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parms)
	{
		if((state.getDomain()!=null)&&(parms.trim().length()==0))
			return new SMTPReply("503 "+state.localHostName()+" Duplicate HELO/EHLO"+SMTPState.CR, false);
		else
		if(parms.trim().length()==0)
			return new SMTPReply("501 HELO requires domain address"+SMTPState.CR, false);
		state.setDomain(parms);
		return new SMTPReply("250 "+state.localHostName()+" Hello "+state.clientHostName()
			+" ["+state.clientHostAddress()+"], pleased to meet you"+SMTPState.CR, false);
	}

	@Override
	public String getHelp()
	{
		return "214-HELO <hostname>"+SMTPState.CR+
				"214-    Introduce yourself."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}
}
