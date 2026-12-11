package com.planet_ink.coffee_smtp.commands;

/*
   Copyright 2026-2026 Bo Zimmerman

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

	   http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
*/
import java.util.LinkedHashMap;
import java.util.Map;

import com.planet_ink.coffee_smtp.smtp.SMTPReply;
import com.planet_ink.coffee_smtp.smtp.SMTPState;

/**
 * The abstract base class of the SMTP commands.
 *
 * @author Bo Zimmerman
 */
public abstract class Command
{
	/**
	 * The registered command handlers, keyed by command word, in
	 * registration order -- HELP lists its topics from this
	 * map, so new commands appear there automatically.
	 */
	public static Map<String,Command> commandMap = new LinkedHashMap<String,Command>();

	/**
	 * The interface a command class implements to receive the
	 * client response lines of an in-progress AUTH negotiation.
	 *
	 * @author Bo Zimmerman
	 */
	public interface AuthTerminator
	{
		/**
		 * Handles an auth line.
		 *
		 * @param state the session state
		 * @return the response to send to the peer
		 */
		public SMTPReply endOfAuth(final SMTPState state);
	}
	
	/**
	 * The data terminator handler.
	 *
	 * @author Bo Zimmerman
	 */
	public interface DataTerminator
	{
		/**
		 * Processes the end of DATA: assembles the pending
		 * message, asks the MailStore to deliver it.
		 *
		 * @param state the session state holding the pending transaction
		 * @return the transaction reply to send
		 */
		public SMTPReply endOfData(final SMTPState state);
	}	

	private final static DataTerminator dataTerminator = new Data();
	private final static AuthTerminator authTerminator = new Auth();

	protected final String command;

	protected Command(final String commandName)
	{
		this.command = commandName;
	}

	private final static Command[] commands = new Command[]
	{
		new Noop(),
		new Helo(),
		new Ehlo(),
		new Mail(),
		new Rcpt(),
		(Command)dataTerminator,
		new Bdat(),
		new Rset(),
		new Help(),
		new Quit(),
		new Vrfy(),
		new Expn(),
		new Verb(),
		new Etrn(),
		new Starttls(),
		new Auth()
	};

	static
	{
		for(final Command c : commands)
		{
			commandMap.put(c.command, c);
		}
	}

	/**
	 * The command this handler serves, such as
	 * "MAIL" for the SMTP "MAIL FROM:<sender>" command.
	 *
	 * @return the exact command matched against cmd tokens
	 */
	public String getCommand()
	{
		return command;
	}

	/**
	 * Executes this command against the given session state
	 * and command parameter, returning the SMTPReply to queue
	 * and deliver to the client.
	 *
	 * @param state the accumulated session state, including streams
	 * @param parms everything that followed the SPACE after the command
	 * @return the reply for the session loop, or null for no reply
	 */
	public abstract SMTPReply execute(final SMTPState state, final String parms);

	/**
	 * Returns this command's HELP topic text, as complete 214
	 * reply lines (each ending with a CR). Commands with a
	 * documented topic override this; the default is a
	 * generic entry that at least names the verb.
	 *
	 * @return the help block for this command
	 */
	public String getHelp()
	{
		return "214-"+command+SMTPState.CR+
				"214-    No detailed help available."+SMTPState.CR+
				"214 End of HELP info"+SMTPState.CR;
	}

	/**
	 * Returns the command handler for the given verb, or null if unknown.
	 *
	 * @param cmd the uppercase command to look up
	 * @return the command handler for that verb, or null when unknown
	 */
	public static Command getCommand(final String cmd)
	{
		return commandMap.get(cmd);
	}

	/**
	 * Returns the DATA end-of-message hook.
	 *
	 * @return the DATA end-of-dot hook
	 */
	public static DataTerminator getDataTerminator()
	{
		return dataTerminator;
	}

	/**
	 * Returns the AUTH negotiation consumer
	 *
	 * @return the registered AUTH command object
	 */
	public static AuthTerminator getAuthTerminator()
	{
		return authTerminator;
	}
}
