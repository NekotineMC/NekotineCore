# NekotineCore

Bibliotheque utilitaire pour faire des plugins minecraft avec papermc.

## Modules

Le *NekotineCore* est composé de plusieurs modules qui peuvent être chargé par le plugin.

Les modules ne sont pas indépendants et peuvent communiquer entre eux.

***

Voici la liste des modules:

- `TickingModule` ✓

	Ce module envoit un évènement bukkit chaque tick.  
	Il intègre aussi des informations pour se repèrer dans le temps sur des intervales prédéfinits.
	
	> Ce module est optimisable.

- `VisibilityModule` ✓

	Permet de rendre un joueur invisible pour d'autres.  
	**Ce module n'utilise pas d'effet d'invisibilité et n'est donc pas compatible avec l'effet de** ***Glow***.
	
	> Le sont des bruits de pas est encore là -> changer le craft player à la connexion.

- `ProjectileModule` ✓

	Un module pour faire des projectiles personnalisés facilement.  
	Il permet de détecter lorsque les entités projectiles touchent un mur, une autre entité, ou après un certain temps.
	
	> XxGoldenbluexX devra jetter un oeil.

- `UsableModule` ✓

	Module pour faciliter la gestion des interactions entre un joueur et un ItemStack.

- `ItemChargeModule` ✓

	Module pour gérer une charge, par exemple pour charger un sort.  
	Il permet de détecter lorsqu'un joueur réalise une action (avec ou sans item précis) sur une durée donnée.
	
	> XxGoldenbluexX devra jetter un oeil.
	
- `CustomEffectModule` ✓

	Module pour gérer des effets s'appliquant à une cible pour une personne.  
	Les effets sont superposables et sont définits par une duration, une puissance, une cible et un observateur.

- `DamageModule` ✓

	Module ayant pour objectif de remplacer le système de dégats par défaut de *minecraft* pour éviter les temps
	d'invincibilités et permettre une meilleur flexibilitée.
	
	> XxGoldenbluexX devra jetter un oeil.

- `ChargeModule` ✓

	Module pour faire facilement des temps de recharge.
	Il permet de faire des décomptes que l'on peut afficher ensuite aux joueurs, dans leurs barres d'expériences ou avec des sons.

- `BowChargeModule` ✓

	Module pour gérer une charge à l'arc.
	Il permet de détecter lorsqu'un joueur charge son arc sur un temps donné, lorsque celui-ci tire sa flèche, ou annulle son tir.
	
	> XxGoldenbluexX devra jetter un oeil.
	
- `LobbyModule` ⧖

	Module pour configurer une partie avant de la lancer.
	Il permet aux joueurs de créer un lobby, y rentrer et d'y configurer une partie avec des interfaces graphiques 	avant de la lancer.
	
- `MapModule` ⧖

	Module pour permettant au développeurs de créer facilement une carte pour un mode de jeu à partir de composants de    	base.
	Ce module gère les commandes pour éditer les cartes et pour les enregistrer.

- `BotRoster` ⧖

	**Pour ajouter des bots à un mini-jeu, commencer par le guide : [`bots/README.md`](bots/README.md) (en anglais).**  
	Module (dans le module Gradle `bots`, NMS, épinglé sur une version de Minecraft) pour faire apparaître des bots : de faux joueurs côté serveur que le serveur, les autres plugins et ProtocolLib voient comme de vrais joueurs (`PlayerJoinEvent`/`PlayerQuitEvent`, `getOnlinePlayers()`, UUID hors-ligne dérivé du nom).  
	Il permet de faire apparaître (`spawn`), lister (`list`) et retirer (`remove`) des bots, depuis le thread principal uniquement. Chaque tick, il fait tourner leur connexion et répond aux accusés du client (téléportation, keep-alive, joueur chargé). `unload()` retire tous les bots.  
	Chaque tick, il lance un `BotTickEvent` par bot (après les accusés, avant l'envoi) ; à leur départ, il efface leurs fichiers sauvegardés selon `BotWipe` (tout par défaut) ; une erreur de la bibliothèque sur un bot le passe `FAILED` (toujours connecté, plus tické) sans arrêter les autres.  
	À sa création, un auto-test résout chaque accès NMS des classes internes : s'il échoue (souvent après une mise à jour de Paper), une erreur nomme chaque accès cassé, les bots sont désactivés (`isAvailable()` faux) et `spawn`/`remove`/`list` lèvent `BotsUnavailableException` ; l'hôte et le serveur continuent de tourner. L'hôte doit résoudre `BotRoster` dans son `onEnable()`.  
	Chaque `Bot` se pilote comme un client (thread principal uniquement) : touches `setForward`/`setBackward`/`setLeft`/`setRight`/`setJump`/`setSneak`/`setSprint`, cap de déplacement `setHeading` (`null` = suit le regard), ou toutes ces touches d'un coup avec `setMovement(MovementKeys)`, qui relâche celles qu'il ne nomme pas, et regard `setLook` ; ils persistent jusqu'au prochain changement et, après le `BotTickEvent`, partent en vrais paquets (entrées, sprint, puis position calculée par la physique du serveur), d'où `PlayerMoveEvent`, `PlayerToggleSneakEvent`, `PlayerToggleSprintEvent`. La commande de sprint part une fois par changement de touche : STOP_SPRINTING au relâchement seulement si le serveur fait sprinter le bot, START_SPRINTING à l'appui seulement si un client pourrait sprinter (avance tenue, pas accroupi, plus de 6 de nourriture ou vol permis), sinon rien et le bot marche, touche tenue ; un bot qui sprinte et tombe à 6 de nourriture ou moins (sans vol permis) envoie STOP_SPRINTING une fois, touche tenue, comme un client ; si le serveur ne fait pas sprinter le bot alors que la touche reste tenue (appui sans pouvoir sprinter, coup en sprintant, `PlayerToggleSprintEvent` annulé), le bot envoie START_SPRINTING à un tick suivant, comme un client, seulement s'il pourrait sprinter (vivant, avance tenue, pas accroupi, assez de nourriture ou vol permis), au plus une fois tous les 10 ticks ; l'avance conditionne ce renvoi mais ne relâche jamais la touche. Non modélisés : murs, objet utilisé, Cécité, monture, élytres. `Body.canSprint()` lit la règle de nourriture du client.  
	Mains, commandes et chat : `setSlot` (emplacement de la barre, persiste) et des actions ponctuelles envoyées une fois, dans l'ordre d'appel, après la position : `useItem`, `useItemOn`, `leftClick`, `startBreaking`, `attack`, `interact`, `swapHands`, `sendCommand`, `sendChat` (message de chat non signé : refusé, avec un avertissement dans le journal, par un serveur qui impose les profils sécurisés) et `respawn` (mort, le bot envoie ses touches relâchées ; il répond à chaque réapparition par l'accusé « joueur chargé », puis renvoie ses touches tenues).  
	La vélocité que le serveur envoie à l'entité du bot (recul d'un coup, `setVelocity` d'un plugin, recul d'une explosion) s'applique comme sur un client : le pas de physique suivant part d'elle, donc un bot frappé recule comme un joueur ; une téléportation le pose toujours sans vélocité.

- `PathFinder` ⧖

	Port de recherche de chemin (`fr.nekotine.core.navigation`, API Paper uniquement) pour un corps de la taille d'un joueur : `find(from, to, rule)`, appelé sur le thread principal, rend un `CompletableFuture<PathResult>` (le `Pathfinder.PathResult` de Paper) complété sur le thread principal. Les points sont des positions de bloc des pieds, départ en premier ; un but inatteignable donne le chemin vers le point atteint le plus proche, avec `canReachFinalPoint()` faux. La `PathRule` de l'appelant retire des positions et ajoute un coût, en ne lisant le monde que par la `BlockView` qu'on lui donne ; sa méthode `passage` peut aussi remplacer, pour cette recherche et ce corps seulement, ce qu'est un bloc (`Passage` : `OPEN` traversable, `FLOOR` sol, `BLOCKED` infranchissable, `DEFAULT` le bloc tel qu'il est), par exemple une porte de jeu qui s'ouvre pour un seul rôle ; `HintedPathResult` indique en plus comment chaque point est atteint (`PathMove` : `WALK`, `STEP_UP`, `DROP`, `DOOR`, `GAP_JUMP`, `SNEAK`, `CLIMB`, `PARKOUR`, `SWIM`) et, par `getHop`, comment se fait un saut `PARKOUR` (`Hop` : portée, hauteur, appui, bande où atterrir, pilier à contourner) ; un chemin qui annonce un point `PARKOUR` doit donner son `Hop`, et un chemin qui en enveloppe un autre doit relayer `getHop`, sinon `PathWalker` le refuse. `find(from, to, rule, pace)` cherche pour une allure (`Pace`) : une implémentation peut n'offrir que les déplacements faisables à cette allure et compter chacun en temps de trajet, pour rendre le chemin le plus rapide plutôt que le plus court ; par défaut l'allure est ignorée et l'appel passe à `find(from, to, rule)`.  
	Implémentation : `AStarPathFinder` (paquet `astar`), un A* sur grille. Il copie les chunks chargés de la zone (boîte départ/arrivée plus une marge) sur le thread principal sans jamais en charger, cherche dans une tâche asynchrone (la règle n'y voit que cette copie ; une recherche qui échoue est journalisée une fois puis rend le futur en erreur ; si le plugin est désactivé avant la fin, le futur peut ne jamais se compléter) avec un budget de nœuds, et donne le même chemin pour les mêmes entrées. Déplacements : marche sur 8 directions, montée d'un bloc et chute jusqu'à 3 blocs (16 là où le monde ne fait pas de dégâts de chute), droites ou en diagonale (une diagonale seulement si les deux côtés sont libres à chaque niveau que le corps traverse, et jamais pour entrer dans une porte ou en sortir ; la règle est aussi consultée sur ces côtés). Une montée ou une chute en diagonale ne prend donc qu'un coin saillant (bloc isolé, coin de corniche) : vers une marche large ou depuis un rebord droit, le chemin reste en zigzag ; une montée en diagonale veut aussi le bloc au-dessus de la tête au départ libre de toute porte, là où une montée droite le veut seulement franchissable. Portes en bois et tapis traversables ; les blocs partiels (dalles, escaliers, couches de neige) comptent à leur vraie hauteur ; l'eau se nage en surface ; échelles, lianes et échafaudages se grimpent (`CLIMB`) ; barrières, murets et vitres se contournent dans leur propre bloc quand le corps y passe ; un passage bas se franchit accroupi (`SNEAK`) ; lave et blocs dangereux bloquent ; pas de cache. Sauts de trou (`GAP_JUMP`) en ligne droite sur un axe : de 1 à 3 colonnes sans sol vers un bloc au même niveau, jusqu'à 2 vers un bloc un niveau plus haut, jusqu'à 3 vers un bloc 1 à 3 niveaux plus bas ; le départ libre des pieds à pieds + 2, chaque colonne du trou libre de pieds - 1 (ou du niveau d'arrivée s'il est plus bas) à pieds + 2, l'arrivée libre de ses pieds jusqu'au plus haut des deux niveaux + 2, sans porte nulle part ; vers le bas, aucune colonne du trou n'a de sol au niveau d'arrivée (ce serait une simple chute). La règle est consultée sur les colonnes du trou à chaque niveau de pieds traversé et sur les niveaux de chute de l'arrivée. Les autres sauts (`PARKOUR` : trou en diagonale, neo autour d'un mur, saut depuis une échelle ou une liane, saut sous un plafond bas) se prennent jusqu'où `ParkourReach` les a mesurés. Les coûts sont des temps de trajet à l'allure de la recherche, en unités de marche (un bloc marché coûte 1, comme pour `PathRule.cost`) : en `SPRINT` et `FASTEST` chaque déplacement coûte son coût de marche × 0,769 (vitesse de marche / vitesse de sprint) et un saut de trou de n blocs (n + 1) × 0,674 (vitesse en saut en sprint) ; en `WALK` (et pour `find` sans allure) seuls les trous d'un bloc sont sautés, sans sprint, pour 2.

- `PathWalker` ⧖

	Marcheur à la manière d'un mob vanilla (`fr.nekotine.core.navigation`, API Paper uniquement) : il fait suivre n'importe quel `PathResult` (d'un `PathFinder` ou d'un mob vanilla) à un `Body`, sans le modifier et avec son propre curseur, en écrivant mouvement, regard et (pour les portes) mains en priorité `WALKER`. L'appelant appelle `tick()` une fois par tick du corps, depuis son événement de tick (`BotTickEvent` pour un bot) ; aucun écouteur ni tâche propre. Marches d'un bloc sautées, chutes marchées, trous sautés (deux points consécutifs à plus d'un bloc l'un de l'autre sur un axe : le corps vise l'arrivée, avance tenue, sprint tenu en `SPRINT`, ou en `FASTEST` s'il peut sprinter, pendant l'élan comme en l'air, et saute une fois au sol au niveau du départ, à `GAP_TAKEOFF` (0,3) bloc au-delà du centre du bloc de départ ; l'arrivée n'est atteinte qu'une fois posé ; un trou de plus d'un bloc demande le sprint : en `WALK`, ou si `Body.canSprint()` est faux, le walker rend `STUCK` sur le départ, sans sauter), porte en bois fermée sur le point suivant ouverte d'un clic droit (au plus une fois tous les 10 ticks), sans indices requis.  
	`tick()` rend un `WalkStatus` : `IDLE`, `WALKING`, `ARRIVED` (à 0,5 bloc du centre du dernier point, à son niveau, chemin atteignant son but) ou `STUCK` (aucun progrès pendant `stuckTicks`, 40 par défaut, ou fin d'un chemin qui n'atteint pas son but) ; à l'arrêt il écrit une fois un mouvement neutre, puis plus rien. `setPace(Pace.WALK | Pace.SPRINT | Pace.FASTEST)` choisit l'allure (`WALK` par défaut), gardée d'une marche à l'autre et appliquée dès le tick suivant, même en pleine marche : en `SPRINT` le walker tient sprint à chaque tick où il avance (un bot affamé garde la touche mais marche), et le relâche à l'arrêt et en attendant un premier chemin. En `FASTEST` il choisit lui-même, à chaque tick, le déplacement le plus rapide : saut en sprint (touches sprint et saut tenues, l'élan vient de la physique du corps) sur une ligne droite plate (points d'un même niveau, un pas dans la même direction droite ou diagonale, sans porte) quand le corps est au sol près de la ligne, à au moins `SPRINT_JUMP_STRETCH` (5) blocs de son dernier point et que le bloc au-dessus de la tête (pieds + 2) est libre sur toutes les colonnes jusque-là (côtés d'une diagonale compris) ; sprint ailleurs ; marche si `Body.canSprint()` est faux (saut seulement pour une marche). Un virage, une marche, une chute ou une porte termine la ligne : le corps atterrit avant. Un corps en l'air au-dessus d'un point plat l'a atteint. `walkTo(goal, finder, rule)` suit un but mobile, en cherchant à l'allure du walker (`find(..., pace)`) : il recherche un chemin quand le but a bougé d'au moins un bloc, continue l'ancien chemin en attendant, et bascule au tick suivant sans tick neutre ; un corps en l'air au-dessus d'un trou ou d'une chute garde l'ancien chemin jusqu'à l'atterrissage, d'où part aussi une nouvelle recherche. `rewalkTo(goal, finder, rule)` recommence une marche, par exemple quand la règle change en route, sans lâcher les touches : le corps continue l'ancien chemin jusqu'à ce que le nouveau arrive, et `getPath()` rend `null` en attendant. Lignes droites (chemins à tout angle) : le chemin dit où le corps peut aller, le walker choisit comment le parcourir. Au sol, il cherche le point le plus lointain (au plus `LOOKAHEAD`, 12 points après le point courant) qu'il peut rejoindre en ligne droite et y va tout droit au lieu de zigzaguer de centre en centre à 45° : la ligne ne remplace que des marches à plat et des marches d'un bloc (une chute, un trou ou une porte la termine avant), doit être plus courte que le bout de chemin qu'elle remplace, et la boîte du corps élargie de `LINE_MARGIN` (0,2) bloc, balayée le long de la ligne, ne passe que sur des colonnes avec un sol et des blocs pieds et tête libres (hors portes) selon le modèle de blocs de l'A* (`physics.BlockModel`), en ne montant que d'un bloc à la fois, avec la place pour la tête au-dessus des colonnes d'avant chaque montée. Avec `walkTo`, la règle s'applique comme dans une recherche (`passage` sur une `BlockView` du monde réel, `allows` sur chaque colonne balayée, `cost` nul hors des points du chemin) ; avec `follow`, `PathRule.ANY`. Au plus `MAX_LINE_CHECKS` (4) lignes vérifiées par tick. Sur une ligne, le corps saute une montée au sol à `RISE_REACH` (0,6) bloc avant elle (`SPRINT_RISE_REACH`, 1,3, en sprint), et en `FASTEST` saute en sprint le long de la ligne s'il reste `SPRINT_JUMP_STRETCH` blocs avant la prochaine montée ou la fin de la ligne. Un corps poussé à plus de `LINE_MARGIN` de sa ligne revient au point qui suit le plus proche, puis cherche une nouvelle ligne. L'A* et ses coûts ne changent pas. Ni nage, ni échelles, ni fermeture de portes, ni téléportation.

- `MeleeController` ⧖

	Combat au corps à corps générique (`fr.nekotine.core.combat`, API Paper uniquement) pour un `Body` : l'appelant l'engage sur une cible (`engage`), avec une distance de garde (`setStandoff`, 0 = au plus près) et une politique de placement (`setPositioning`, un `MeleePositioning`). À chaque tick engagé, il vise le centre de la boîte de la cible et, si le temps de recharge est prêt (`getAttackCooldown()` à 1, lu sur le serveur), si la boîte est à portée de l'œil (`ENTITY_INTERACTION_RANGE` moins une marge de 0,5 bloc) et en ligne de vue, il frappe, en priorité `MELEE` (au-dessus du marcheur, sous le cerveau). Il n'écrit jamais les touches de mouvement : il déplace le but du `PathWalker` (`walkTo`). Comme le marcheur, il n'a aucun écouteur : l'appelant appelle `tick()` puis celui du marcheur depuis l'événement de tick du corps. `disengage()`, ou une cible morte, invalide ou partie dans un autre monde, arrête le marcheur ; dès le tick suivant il n'écrit plus rien.  
	Politiques fournies : `closeIn()` (but sur la ligne cible→corps, à la distance de garde de la cible) et `cutRetreat(retraite)` (but sur la ligne cible→point de retraite, à `max(garde, 1)` bloc de la cible, ou au point de retraite s'il est plus près) ; garder ses distances ou tourner autour restent possibles comme nouvelles politiques. Le contrôleur ne touche jamais l'allure : l'appelant la règle sur le walker (`PathWalker.setPace`). Ni blocage, ni arc, ni coups critiques ; l'appelant choisit l'arme (l'emplacement).
	
***

## Autres

Le NekotineCore propose aussi d'autres outils tel que:

- `Text` et `TextColor` pour unifier la disposition et la couleur des messages dans le chat, pour plus de cohérance pour l'utilisateur.  
- `UtilEntity` pour modifier et faire des tests sur des entités ou sur leurs enfants.
- `UtilEvent` pour enregistrer des listeners ou faire des tests sur les objets en rapport avec les events Bukkit.
- `UtilGear` pour modifier et faire des tests sur tout ce qui a un rapport avec les items.
- `UtilMath` pour réaliser des calculs mathématiques précis.
- `UtilMobAi` Classe utilitaire pour faciliter la gestion des IA des mobs.
- `UtilTime` pour réaliser et faires des tests sur des données temporelles.
- `UtilParticle` pour réaliser des paternes prédéfinis avec des particules.
- `UtilInventory` pour interragire facilement avec les inventaires et pour créer facilement des interfaces graphiques (Menu type coffre).
- `AutoWrapper` et `WrapperBase` pour avoir un système de Wrapping générique.
- `Snapshot` pour permettre la sauvegarde d'un élément à un instant précis.

***

### A propos de ce document

Ce document à pour but d'avoir une vue d'ensemble sur les différentes fonctionnalités du core pour pouvoir piocher dedant facilement et ne pas refaire des choses plusieurs fois.

***

Je laisse ici des charactère spéciaux pour remplir ce document facilement.  

✓ Fonctionel  
⧖ En développement  
🞪 Non réalisé (en projet)  

***

je laisse aussi un peut de documentation pour le Markup. Pour plus d'informations voir [ici](https://www.markdownguide.org/basic-syntax).

	# Titre 1
	## Titre 2
	### Titre 3
	...
	###### Titre 6
	
	*italique*
	**gras**
	***italique + gras***
	
	Pour mettre à la ligne, il fait finir la ligne précédente avec 2 espaces
	
	> Message dans un carré (Blockquotes)
	>
	> Ces messages peuvent être formatés (italique, gras, titre, liste, etc)
	>> Ces messages peuvent être emboités comme ceci.
	
	1. Liste avec un ordre
	2. 0
	3. 0
	
	- Liste sans ordre
	- 0
	- 0
	
	- Tous les types de liste peuvent être emboités
		- En utilisant une tabulation (ou 4 espaces)
	
		Des zones de code peuvent être faites en les tabulant (ou 4 espaces)
		Ces zones ne peuvent pas être formatées (logique).
	
	On peut mettre en évidence des `mots` (comme par exemple ceux issues de languages de programation)
	
	[Un lien](http://monAdresse.com)
	
	![Une image](http://monAdresse.com)
