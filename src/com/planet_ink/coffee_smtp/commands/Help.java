package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the HELP command: looks the requested topic up in the
 * command registry and returns that command's own help block, or
 * the master topic list, all as verbatim a verbatim copy of the
 * traditional tables as it has responded for decades.
 *
 * @author Bo Zimmerman
 */
public class Help extends Command
{
	public Help()
	{
		super("HELP");
	}

	private final static String cr=SMTPState.CR;

	/**
	 * The DSN topic is not a command -- it documents the ESMTP
	 * parameters of MAIL FROM and RCPT TO, so it lives here.
	 */
	private final static String dsnHelp=
		"214-MAIL FROM: <sender> [ RET={ FULL | HDRS} ] [ ENVID=<envid> ]"+cr+
		"214-RCPT TO: <recipient> [ NOTIFY={NEVER,SUCCESS,FAILURE,DELAY} ]"+cr+
		"214-                     [ ORCPT=<recipient> ]"+cr+
		"214-    SMTP Delivery Status Notifications."+cr+
		"214-Descriptions:"+cr+
		"214-    RET     Return either the full message or only headers."+cr+
		"214-    ENVID   Sender's \"envelope identifier\" for tracking."+cr+
		"214-    NOTIFY  When to send a DSN. Multiple options are OK, comma-"+cr+
		"214-    delimited. NEVER must appear by itself."+cr+
		"214-    ORCPT   Original recipient."+cr+
		"214 End of HELP info"+cr;

	@Override
	public SMTPReply execute(final SMTPState state, final String parm)
	{
		String resp;
		final String topic=parm.toUpperCase();
		if(topic.length()==0)
		{
			resp=("214-This is "+state.getServerVersion()+cr+
			"214-Topics:"+cr+
			"214-    HELO    EHLO    MAIL    RCPT    DATA"+cr+
			"214-    RSET    NOOP    QUIT    HELP    VRFY"+cr+
			"214-    EXPN    VERB    ETRN    DSN"+cr+
			"214-For more info use \"HELP <topic>\"."+cr+
			"214-For local information send email to your local postmaster."+cr+
			"214 End of HELP info"+cr);
		}
		else
		{
			final Command cmd=Command.getCommand(topic);
			if(cmd != null)
				resp=cmd.getHelp();
			else
			if(topic.equals("DSN"))
				resp=dsnHelp;
			else
				resp=("504 Help topic \""+topic+"\" unknown"+cr);
		}
		return new SMTPReply(resp, false);
	}
}
