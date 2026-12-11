package com.planet_ink.coffee_smtp.commands;

import java.util.ArrayList;
import java.util.List;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * Handles the HELP command: looks the requested topic up in the
 * command registry and returns that command's own help block, or
 * the master topic list, all as a verbatim copy of the traditional
 * tables as it has responded for decades.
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
	 * how many topics are packed onto one reply line
	 */
	private final static int topicColumns=5;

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

	/**
	 * Builds the master topic table from the command registry, so
	 * any command that is added gets a topic automatically. The
	 * non-command DSN topic is appended after them.
	 *
	 * @return the topic list as 214- reply lines, without a CR after
	 */
	private static String topicTable()
	{
		final List<String> topics=new ArrayList<String>();
		for(final Command cmd : commandMap.values())
			topics.add(cmd.getCommand());
		topics.add("DSN");
		int width=8;
		for(final String topic : topics)
			if((topic.length()+1)>width)
				width=topic.length()+1;
		final StringBuilder table=new StringBuilder();
		for(int i=0;i<topics.size();i++)
		{
			final String topic=topics.get(i);
			if((i%topicColumns)==0)
			{
				if(i>0)
					table.append(cr);
				table.append("214-    ");
			}
			table.append(topic);
			if(((i%topicColumns)!=(topicColumns-1))&&(i<topics.size()-1))
				for(int pad=topic.length();pad<width;pad++)
					table.append(' ');
		}
		return table.toString();
	}

	@Override
	public SMTPReply execute(final SMTPState state, final String parm)
	{
		String resp;
		final String topic=parm.toUpperCase();
		if(topic.length()==0)
		{
			resp=("214-This is "+state.getServerVersion()+cr+
			"214-Topics:"+cr+
			topicTable()+cr+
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

	@Override
	public String getHelp()
	{
		return "214-HELP [ <topic> ]"+cr+
				"214-    Supply helpful information.  With no topic, the list"+cr+
				"214-    of available topics is returned."+cr+
				"214 End of HELP info"+cr;
	}
}
