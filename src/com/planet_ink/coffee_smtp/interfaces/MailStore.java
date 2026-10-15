package com.planet_ink.coffee_smtp.interfaces;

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
/**
 * Determines whether mail senders are acceptable, whether
 * SMTP mail recipients are acceptable, and where the fully parsed
 * bytes of any accepted mail are delivered.
 *
 * @author Bo Zimmerman
 */
public interface MailStore
{
	/**
	 * Called at the MAIL FROM command to determine whether the given
	 * sender is permitted to send mail here at all.
	 *
	 * @param sender the full sender address, or "" for a null sender
	 * @return null to use the default 2xx reply, or the exact response string
	 */
	public String checkSender(final String sender);

	/**
	 * Called at the RCPT TO command to determine whether the server
	 * should accept incoming mail for the given recipient, and to
	 * decide the SMTP response for it.
	 *
	 * @param recipient the full recipient address given, such as "uni@domain.com"
	 * @param sender the sender address from checkSender, or null before MAIL
	 * @return null to use the default 2xx reply, or the exact response string
	 */
	public String checkRecipient(final String recipient, final String sender);

	/**
	 * Returns the number of messages currently stored in the mail
	 * box belonging to the given recipient, permitting the server
	 * to enforce per-mail-box message-quota policies.
	 *
	 * @param recipient the full recipient address given, such as "uni@domain.com"
	 * @return the number of messages in the box, or 0 if not known
	 */
	public int messageCount(final String recipient);

	//TODO: everything in 'deliver' should already be in MailMessage
	
	/**
	 * Deliver a fully received message into the mail box belonging
	 * to the given recipient, and report the SMTP protocol response
	 * for the end of the DATA command.
	 *
	 * @param from the sender address from checkSender
	 * @param to the full recipient address
	 * @param rawMessage the complete unparsed SMTP DATA block from the peer
	 * @param message the parsed representation of the same message
	 * @param receivedHeader the Received trace header for the message
	 * @return null to use the default 2xx reply, or the exact response string
	 */
	public String deliver(final String from, final String to, final String rawMessage, final MailMessage message, final String receivedHeader);

	/**
	 * Optional hook called at the end of the AUTH command when the
	 * peer submits login credentials (SMTP AUTH LOGIN or PLAIN).
	 *
	 * @param user the user name the peer authenticated with
	 * @param password the password the peer submitted
	 * @return null to use the default 2xx reply, or the exact response string
	 */
	public default String authorize(final String user, final String password) { return null; }

	/**
	 * Optional hook called by the DATA command end instead of
	 * {@link #deliver(String, String, String, MailMessage, String)}
	 * whenever the pending transaction carries RFC 3461 DSN
	 * information.
	 *
	 * @param from the sender address from checkSender
	 * @param to the full recipient address
	 * @param rawMessage the complete unparsed SMTP DATA block from the peer
	 * @param message the parsed representation of the same message
	 * @param receivedHeader the Received trace header for the message
	 * @param notify this recipient's NOTIFY parameter, or null
	 * @param orcpt this recipient's ORCPT parameter, or null
	 * @param ret the transaction's RET parameter: FULL or HDRS, or null
	 * @param envid the transaction's ENVID parameter, or null
	 * @return null to use the default 2xx reply, or the exact response string
	 */
	public default String deliverDSN(final String from, final String to, final String rawMessage, final MailMessage message, final String receivedHeader, final String notify, final String orcpt, final String ret, final String envid)
	{
		return deliver(from, to, rawMessage, message, receivedHeader);
	}
}
