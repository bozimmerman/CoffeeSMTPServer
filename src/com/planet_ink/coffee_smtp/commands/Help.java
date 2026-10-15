package com.planet_ink.coffee_smtp.commands;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the HELP command: returns topic help for the verb
 * the client asks about, or the master topic list, all as
 * verbatim a verbatim copy of the traditional tables as it
 * has responded for decades.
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
		if(topic.equals("NOOP"))
		{
			resp=("214-NOOP"+cr+
			"214-    Do nothing."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("HELO"))
		{
			resp=("214-HELO <hostname>"+cr+
			"214-    Introduce yourself."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("EHLO"))
		{
			resp=("214-EHLO"+cr+
			"214-    Introduce yourself, and request extended SMTP mode."+cr+
			"214-Possible replies include:"+cr+
			"214-    SEND            Send as mail                    [RFC821]"+cr+
			"214-    SOML            Send as mail or terminal        [RFC821]"+cr+
			"214-    SAML            Send as mail and terminal       [RFC821]"+cr+
			"214-    EXPN            Expand the mailing list         [RFC821]"+cr+
			"214-    HELP            Supply helpful information      [RFC821]"+cr+
			"214-    TURN            Turn the operation around       [RFC821]"+cr+
			"214-    8BITMIME        Use 8-bit data                  [RFC1652]"+cr+
			"214-    SIZE            Message size declaration        [RFC1870]"+cr+
			"214-    VERB            Verbose                         [Allman]"+cr+
			"214-    ONEX            One message transaction only    [Allman]"+cr+
			"214-    CHUNKING        Chunking                        [RFC1830]"+cr+
			"214-    BINARYMIME      Binary MIME                     [RFC1830]"+cr+
			"214-    PIPELINING      Command Pipelining              [RFC1854]"+cr+
			"214-    DSN             Delivery Status Notification    [RFC1891]"+cr+
			"214-    ETRN            Remote Message Queue Starting   [RFC1985]"+cr+
			"214-    XUSR            Initial (user) submission       [Allman]"+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("MAIL"))
		{
			resp=("214-MAIL FROM: <sender> [ <parameters> ]"+cr+
			"214-    Specifies the sender.  Parameters are ESMTP extensions."+cr+
			"214-    See \"HELP DSN\" for details."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("DATA"))
		{
			resp=("214-DATA"+cr+
			"214-    Following text is collected as the message."+cr+
			"214-    End with a single dot."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("RSET"))
		{
			resp=("214-RSET"+cr+
			"214-    Resets the system."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("QUIT"))
		{
			resp=("214-QUIT"+cr+
			"214-    Exit SMTP."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("VRFY"))
		{
			resp=("214-VRFY <recipient>"+cr+
			"214-    Verify an address.  If you want to see what it aliases"+cr+
			"214-    to, use EXPN instead."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("EXPN"))
		{
			resp=("214-EXPN <recipient>"+cr+
			"214-    Expand an address.  If the address indicates a mailing"+cr+
			"214-    list, return the contents of that list."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("VERB"))
		{
			resp=("214-VERB"+cr+
			"214-    Not implemented in this server."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("ETRN"))
		{
			resp=("214-ETRN [ <hostname> | @<domain> | #<queuename> ]"+cr+
			"214-    Not implemented in this server."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("DSN"))
		{
			resp=("214-MAIL FROM: <sender> [ RET={ FULL | HDRS} ] [ ENVID=<envid> ]"+cr+
			"214-RCPT TO: <recipient> [ NOTIFY={NEVER,SUCCESS,FAILURE,DELAY} ]"+cr+
			"214-                     [ ORCPT=<recipient> ]"+cr+
			"214-    SMTP Delivery Status Notifications."+cr+
			"214-Descriptions:"+cr+
			"214-    RET     Return either the full message or only headers."+cr+
			"214-    ENVID   Sender's \"envelope identifier\" for tracking."+cr+
			"214-    NOTIFY  When to send a DSN. Multiple options are OK, comma-"+cr+
			"214-    delimited. NEVER must appear by itself."+cr+
			"214-    ORCPT   Original recipient."+cr+
			"214 End of HELP info"+cr);
		}
		else
		if(topic.equals("RCPT"))
		{
			resp=("214-RCPT TO: <recipient> [ <parameters> ]"+cr+
			"214-    Specifies the recipient.  Can be used any number of times."+cr+
			"214-    Parameters are ESMTP extensions.  See \"HELP DSN\" for details."+cr+
			"214 End of HELP info"+cr);
		}
		else
			resp=("504 Help topic \""+topic+"\" unknown"+cr);
		return new SMTPReply(resp, false);
	}
}
