# Compilator si Runtime
JAVAC = javac
JAVA = java

# Classpath-ul.
# Folosim .:../lib/* intre ghilimele in comenzi pentru a include folderul curent (.)
# si toate jar-urile din ../lib/
CP = .:../lib/*

# Numele clasei principale
MAIN = Tema1

# Tinta implicita (daca scrii doar 'make')
default: build

# Regula build: Compileaza toate fisierele .java din directorul curent
build:
	$(JAVAC) -cp "$(CP)" *.java

# Regula run: Ruleaza clasa Main cu argumentele date in ARGS
# Exemplu: make run ARGS="4 articles.txt inputs.txt"
run:
	$(JAVA) -Xmx8G -cp "$(CP)" $(MAIN) $(ARGS)

# Regula clean: Sterge fisierele compilate (.class) si fisierele text generate (.txt)
clean:
	rm -f *.class
	rm -f *.txt

# .PHONY asigura ca make nu confunda aceste comenzi cu fisiere cu acelasi nume
.PHONY: build run clean default
