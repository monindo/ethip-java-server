/**
 * The tags that a server offers to Logix tag clients.
 *
 * <p>A {@link TagStore} holds the tags in memory. Give it to
 * {@link com.monindo.protocol.ethip.server.EthipServer.Builder#tags(TagStore)}. The server then answers the tag
 * services of a Logix controller: Read Tag, Write Tag, their fragmented forms, Read Modify Write, the tag list
 * and the structure templates.
 * {@snippet class=JavadocSnippetsTest region=tags}
 *
 * <h2>Names and scopes</h2>
 * A tag is in the controller scope, or in the scope of one program. The name of a program tag is
 * {@code Program:<program>.<tag>}, for example {@code Program:Main.Step}. The store, the write policy and the
 * {@code onTagWrite} listener all use this full name.
 *
 * <h2>Structures</h2>
 * A {@link StructureDefinition} gives the members and their offsets, as {@link StructureMember} values. The
 * application gives the layout: the server does not compute padding. {@link StructureDefinition#STRING} is the
 * built-in string type.
 * {@snippet class=JavadocSnippetsTest region=structure}
 *
 * <p>Clients can write a tag only when the write policy of the server allows its name.
 */
package com.monindo.protocol.ethip.server.logix;
